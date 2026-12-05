package app.linkdrop;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import org.json.JSONObject;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class TransferService extends Service {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private static final int NOTIFY=51;
    private static final String CHANNEL="transfers";
    private boolean draining;
    private int lastStart;
    private volatile String currentId="";
    private volatile Engine.Task task;
    private long lastNotification;
    private long conservativeUntil;

    @Override public void onCreate() {
        super.onCreate();
        Transfers.init(this);
        NotificationChannel ch=new NotificationChannel(CHANNEL,"Downloads",NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }
    private PendingIntent pending(Intent i,int n,boolean service) {
        int flags=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
        return service?PendingIntent.getService(this,n,i,flags):PendingIntent.getActivity(this,n,i,flags);
    }
    private Notification notice(String title,String text,int pct) {
        Intent open=new Intent(this,MainActivity.class).setAction("app.linkdrop.DOWNLOADS").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Notification.Builder b=new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.notify).setContentTitle(title)
            .setContentText(text).setOnlyAlertOnce(true).setOngoing(true).setContentIntent(pending(open,1,false))
            .setProgress(100,Math.max(0,pct),pct<0).setColor(0xff31584c);
        if(!currentId.isEmpty()) {
            Intent cancel=new Intent(this,TransferService.class).setAction("cancel").putExtra("id",currentId);
            b.addAction(new Notification.Action.Builder(null,"Cancel",pending(cancel,2,true)).build());
        }
        return b.build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        lastStart=startId;
        startForeground(NOTIFY,notice("Linkdrop","Preparing downloads",-1),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (intent!=null && "cancel".equals(intent.getAction())) cancel(intent.getStringExtra("id"));
        if (!draining) {draining=true; worker.submit(this::drain);}
        return START_NOT_STICKY;
    }
    private synchronized void cancel(String id) {
        if (id==null) return;
        JSONObject j=Transfers.get(id);
        if(j==null) return;
        String state=j.optString("state");
        if (!state.equals("active")&&!state.equals("queued")) return;
        Transfers.state(this,id,"canceled","");
        if(id.equals(currentId)&&task!=null) task.cancel();
    }
    private synchronized JSONObject next() {
        JSONObject j=Transfers.claim(this);
        if(j!=null) { currentId=j.optString("id"); task=new Engine.Task(); }
        return j;
    }
    private void drain() {
        JSONObject j;
        while ((j=next())!=null) runJob(j,task);
        main.post(() -> {
            synchronized (this) {
                try {
                    JSONObject snap=new JSONObject(Transfers.snapshot());
                    for (int i=0;i<snap.getJSONArray("jobs").length();i++) {
                        if (snap.getJSONArray("jobs").getJSONObject(i).optString("state").equals("queued")) {
                            worker.submit(this::drain); return;
                        }
                    }
                } catch(Exception ignored) { }
                draining=false; currentId=""; task=null;
                stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(lastStart);
            }
        });
    }
    private void update(String title,String stage,int pct,boolean force) {
        Transfers.progress(pct,stage);
        long now=SystemClock.elapsedRealtime();
        if(force || now-lastNotification>900) {
            lastNotification=now;
            getSystemService(NotificationManager.class).notify(NOTIFY,notice(title,stage+(pct<0?"":" · "+pct+"%"),pct));
        }
    }
    private int fragmentWorkers() {
        try {
            android.net.ConnectivityManager cm=getSystemService(android.net.ConnectivityManager.class);
            android.net.Network network=cm==null?null:cm.getActiveNetwork();
            android.net.NetworkCapabilities caps=network==null?null:cm.getNetworkCapabilities(network);
            boolean unmetered=caps!=null&&caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
            int kbps=caps==null?0:caps.getLinkDownstreamBandwidthKbps();
            PowerManager pm=getSystemService(PowerManager.class);
            ActivityManager am=getSystemService(ActivityManager.class);
            return FragmentPolicy.workers(unmetered,kbps,pm!=null&&pm.isPowerSaveMode(),am!=null&&am.isLowRamDevice(),pm==null?0:pm.getCurrentThermalStatus(),SystemClock.elapsedRealtime()<conservativeUntil);
        } catch(RuntimeException e) {return 2;}
    }
    private void runJob(JSONObject j,Engine.Task operation) {
        String id=j.optString("id"),title=j.optString("title");
        File folder=new File(new File(getCacheDir(),"jobs"),id);
        Uri pending=null; String warning=""; boolean originalFallback=false;
        try {
            if (!folder.mkdirs()) throw new IOException("Could not create temporary download folder.");
            update(title,"Preparing",-1,true);
            JSONObject o=j.getJSONObject("option");
            List<String> args=new ArrayList<>(Arrays.asList("--newline","--progress","--no-simulate","--no-warnings",
                "--progress-template","download:LD|%(progress._percent_str)s|%(info.vcodec)s","--print","post_process:LD_PROCESS %(id)s",
                "-f",o.getString("selector"),"-o",new File(folder,"media.%(ext)s").getPath()));
            if(o.optString("selector").contains("+")) args.addAll(Arrays.asList("--merge-output-format",o.getString("ext")));
            if(o.getString("mode").equals("extract")) args.add("-x");
            String source=j.getString("url");
            boolean music="music".equals(o.optString("mode"));
            if(music){source=Music.resolve(this,operation,o.getJSONObject("track"));args.addAll(AudioQuality.args(o.optString("quality","mp3-320")));}
            int fragments=fragmentWorkers();
            args.addAll(Arrays.asList("--concurrent-fragments",Integer.toString(fragments),"--abort-on-unavailable-fragments"));
            android.util.Log.d("LinkDropTiming","fragment workers="+fragments);
            Engine.Line listener=line -> {
                if(line.startsWith("LD|")) {
                    String[] f=line.split("\\|",-1); int pct=-1;
                    try {pct=Math.max(0,Math.min(100,(int)Double.parseDouble(f[1].replace("%","").trim())));} catch(Exception ignored) {}
                    update(title,f.length>2&&f[2].equals("none")?"Downloading audio":"Downloading media",pct,false);
                } else if (line.contains("LD_PROCESS")||line.startsWith("[Merger]")||line.startsWith("[ExtractAudio]")) {
                    update(title,"Finishing media",-1,true);
                }
            };
            String fresh=music?null:Engine.freshInfo(source);
            boolean completed=false;
            if(fresh!=null){
                File info=new File(folder,"lookup.json");
                try {
                    java.nio.file.Files.write(info.toPath(),fresh.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    List<String> cached=new ArrayList<>(args);cached.addAll(Arrays.asList("--load-info-json",info.getPath()));
                    Engine.run(this,operation,cached,listener);completed=true;
                }catch(Exception e){
                    operation.check();Engine.forgetInfo(source);
                    if(!FragmentPolicy.refreshCached(e.getMessage()))throw e;
                    File[] files=folder.listFiles();if(files!=null)for(File partial:files)Engine.remove(partial);
                    update(title,"Refreshing formats",-1,true);
                }finally{info.delete();}
            }
            if(!completed){args.add("--");args.add(source);Engine.run(this,operation,args,listener);}
            operation.check();
            File[] outputs=folder.listFiles(f -> f.isFile()&&f.getName().matches("media\\.[A-Za-z0-9]{1,8}")&&f.length()>0);
            if (outputs==null||outputs.length!=1) throw new IOException("The media file could not be finalized.");
            File file=outputs[0];
            if(music){
                JSONObject track=o.getJSONObject("track");
                String quality=o.optString("quality","mp3-320");
                update(title,"Preparing audio quality",-1,true);
                MusicFinalize.Result converted=MusicFinalize.finish(file,AudioQuality.extension(quality)!=null,
                    sourceFile->Engine.convertMusic(this,operation,sourceFile,quality),operation::check);
                file=converted.file;originalFallback=converted.fallback;
                if(originalFallback)warning="Requested conversion unavailable; saved downloaded audio in its available format. ";
                update(title,"Adding song information",-1,true);
                File art=null;
                try{art=Engine.normalizeCover(Music.cover(track,folder,operation));}
                catch(Exception e){operation.check();}
                final File cover=art;
                MusicFinalize.Result tagged=MusicFinalize.tag(file,cover,
                    (sourceFile,image)->Engine.tagMusic(this,operation,sourceFile,image,track),operation::check);
                file=tagged.file;
                if(tagged.fallback)warning+="Saved; song metadata could not be embedded. ";
                else if(tagged.coverMissing)warning+=cover==null?"Saved; Spotify cover artwork unavailable. ":"Saved; cover was retrieved but embedding failed. ";
            }
            String ext=file.getName().substring(file.getName().lastIndexOf('.')+1);
            String mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            boolean audio=!o.getString("mode").equals("video");
            if (audio && ext.equals("webm")) mime="audio/webm";
            if (mime==null || audio && !mime.startsWith("audio/")) mime=audio?(ext.equals("m4a")?"audio/mp4":"audio/"+ext):"video/"+ext;
            String safe=title.replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|]","_").trim();
            if(safe.isEmpty()) safe="YouTube";
            if(safe.length()>90) safe=safe.substring(0,safe.offsetByCodePoints(0,Math.min(75,safe.codePointCount(0,safe.length()))));
            ContentValues values=new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME,safe+" ("+(originalFallback?"Source audio":o.getString("label").replace(" · "," "))+")."+ext);
            values.put(MediaStore.Downloads.MIME_TYPE,mime);
            values.put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/Linkdrop");
            values.put(MediaStore.Downloads.IS_PENDING,1);
            pending=getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
            if(pending==null) throw new IOException("Could not create the file in Downloads.");
            Transfers.uri(this,id,pending);
            update(title,"Saving to Downloads",-1,true);
            try(InputStream in=new FileInputStream(file); OutputStream out=getContentResolver().openOutputStream(pending)) {
                if(out==null) throw new IOException("Could not write to Downloads.");
                byte[] buf=new byte[131072]; int len;
                while ((len=in.read(buf))!=-1) {operation.check(); out.write(buf,0,len);}
            }
            synchronized(this) {
                operation.check(); values.clear(); values.put(MediaStore.Downloads.IS_PENDING,0);
                if(getContentResolver().update(pending,values,null,null)!=1) throw new IOException("Could not publish the download.");
                pending=null; Transfers.state(this,id,"done",warning.trim());
            }
        } catch(Exception e) {
            if(FragmentPolicy.backOff(e.getMessage()))conservativeUntil=SystemClock.elapsedRealtime()+120_000L;
            synchronized(this) {
                if(!"canceled".equals(j.optString("state"))) Transfers.state(this,id,"failed",e.getMessage()==null?"Download interrupted. Try again.":e.getMessage());
            }
        } finally {
            if(pending!=null) {
                try {getContentResolver().delete(pending,null,null);} catch(Exception ignored) {}
                Transfers.uri(this,id,null);
            }
            Engine.remove(folder);
        }
    }
    @Override public void onTimeout(int startId,int fgsType) {
        Engine.Task t=task;
        if(t!=null) t.cancel();
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf();
    }
    @Override public void onDestroy() {
        Engine.Task t=task;
        if(t!=null) t.cancel();
        worker.shutdownNow(); super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) {return null;}
}
