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
    private final ExecutorService worker=Executors.newFixedThreadPool(Pipeline.capacity(5));
    private final Pipeline pipeline=new Pipeline();
    private final ExecutorService metadata=Executors.newFixedThreadPool(3);
    private final Semaphore lyricsSlots=new Semaphore(3,true);
    private final Map<String,Engine.Task> active=new LinkedHashMap<>();
    private volatile boolean stopping;
    private final Handler main=new Handler(Looper.getMainLooper());
    private static final int NOTIFY=51;
    private static final String CHANNEL="transfers", COMPLETE="download-complete";
    private int lastStart;
    private long lastNotification;

    @Override public void onCreate() {
        super.onCreate();
        Transfers.init(this);
        NotificationChannel ch=new NotificationChannel(CHANNEL,"Downloads",NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(COMPLETE,"Completed downloads",NotificationManager.IMPORTANCE_DEFAULT));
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
        // Individual cancellation is handled in the persistent download list.
        return b.build();
    }
    private void completion(String id,String title,boolean audio){
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return;
        Intent open=new Intent(this,MainActivity.class).setAction("app.linkdrop.DOWNLOADS").putExtra("jobId",id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Notification n=new Notification.Builder(this,COMPLETE).setSmallIcon(R.drawable.notify).setContentTitle("Download complete")
            .setContentText(title).setStyle(new Notification.BigTextStyle().bigText(title+" · "+(audio?"Audio":"Video")+" saved to Downloads/Linkdrop"))
            .setAutoCancel(true).setContentIntent(pending(open,id.hashCode(),false)).setColor(0xff31584c).build();
        getSystemService(NotificationManager.class).notify(id,52,n);
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        lastStart=startId;
        startForeground(NOTIFY,notice("Linkdrop","Preparing downloads",-1),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if(intent!=null&&"cancel".equals(intent.getAction()))cancel(intent.getStringExtra("id"));
        schedule();
        return START_NOT_STICKY;
    }
    private synchronized void cancel(String id) {
        JSONObject j=id==null?null:Transfers.get(id);if(j==null)return;
        String state=j.optString("state");
        if(!state.equals("active")&&!state.equals("queued"))return;
        if(!j.optString("uri").isEmpty()){
            try(android.database.Cursor c=getContentResolver().query(Uri.parse(j.optString("uri")),new String[]{MediaStore.Downloads.IS_PENDING},null,null,null)){
                if(c!=null&&c.moveToFirst()&&c.getInt(0)==0)return;
            }catch(Exception ignored){}
        }
        Engine.Task t=active.get(id);
        if(t==null){Transfers.state(this,id,"canceled","Download canceled.");Engine.remove(new File(new File(getCacheDir(),"jobs"),id));return;}
        Transfers.state(this,id,"canceling","Stopping download and removing unfinished files…");
        t.cancel();
    }
    private int slots(){
        int preferred=getSharedPreferences("settings",0).getInt("parallel",5);
        PowerManager pm=getSystemService(PowerManager.class);ActivityManager am=getSystemService(ActivityManager.class);
        if((pm!=null&&(pm.isPowerSaveMode()||pm.getCurrentThermalStatus()>=PowerManager.THERMAL_STATUS_MODERATE))||(am!=null&&am.isLowRamDevice()))return 1;
        int limit=Math.max(1,Math.min(5,preferred));
        try{
            android.net.ConnectivityManager cm=getSystemService(android.net.ConnectivityManager.class);
            android.net.Network network=cm==null?null:cm.getActiveNetwork();
            android.net.NetworkCapabilities caps=network==null?null:cm.getNetworkCapabilities(network);
            int kbps=caps==null?0:caps.getLinkDownstreamBandwidthKbps();
            if(kbps>0&&kbps<1500)limit=Math.min(limit,2);
            else if(kbps>0&&kbps<5000)limit=Math.min(limit,3);
        }catch(RuntimeException ignored){}
        return limit;
    }
    private synchronized void schedule(){
        if(stopping)return;
        while(active.size()<Pipeline.capacity(slots())){
            JSONObject j=Transfers.claim(this,active.keySet());if(j==null)break;
            String id=j.optString("id");Engine.Task operation=new Engine.Task();pipeline.register(id);active.put(id,operation);
            worker.submit(()->{operation.bindRunner();try{runJob(j,operation);}finally{
                operation.unbindRunner();pipeline.remove(id);Thread.interrupted();
                main.post(()->{synchronized(this){active.remove(id);if("canceling".equals(j.optString("state")))Transfers.state(this,id,"canceled","Download canceled.");schedule();}});
            }});
        }
        if(active.isEmpty()&&!Transfers.hasQueued()){stopForeground(STOP_FOREGROUND_REMOVE);stopSelf(lastStart);}
    }
    private synchronized void update(String id,String title,String stage,int pct,boolean force){update(id,title,stage,pct,force,"","","");}
    private synchronized void update(String id,String title,String stage,int pct,boolean force,String speed,String downloaded,String eta) {
        JSONObject job=Transfers.get(id);if(job==null||!"active".equals(job.optString("state"))||stopping)return;
        Transfers.progress(id,pct,stage,speed,downloaded,eta);
        long now=SystemClock.elapsedRealtime();
        if(force||now-lastNotification>900){
            lastNotification=now;
            int count=active.size();
            getSystemService(NotificationManager.class).notify(NOTIFY,notice(count>1?"Linkdrop · "+count+" downloads":title,stage+(pct<0?"":" · "+pct+"%"),count>1?-1:pct));
        }
    }
    private int activeCount(){return Math.max(1,pipeline.count(Pipeline.Stage.DOWNLOAD));}
    private void enterStage(String id,String title,Engine.Task operation,Pipeline.Stage stage,String waiting)throws Exception{
        operation.check();
        if(!pipeline.request(id,stage))throw new IOException("Download not attempted after service rate limit. Retry later. (LD-RATE)");
        update(id,title,waiting,-1,true);
        while(!pipeline.tryEnter(id,stage,slots())){
            operation.check();
            if(pipeline.blocked(id))throw new IOException("Download not attempted after service rate limit. Retry later. (LD-RATE)");
            Thread.sleep(150);
        }
        operation.check();
    }
    // Called with service lock held, so cancellation, queue claims and rate-limit handling cannot race.
    private void stopPendingAfterRateLimit(String current){
        Transfers.failQueuedForRateLimit(this);
        for(String id:pipeline.blockPending()){
            if(id.equals(current))continue;
            JSONObject job=Transfers.get(id);Engine.Task task=active.get(id);
            if(job!=null&&task!=null&&"active".equals(job.optString("state"))){
                Transfers.state(this,id,"failed","Provider is limiting requests. Download not attempted; retry later. (LD-RATE)");
                task.cancel();
            }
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
            return FragmentPolicy.workers(unmetered,kbps,pm!=null&&pm.isPowerSaveMode(),am!=null&&am.isLowRamDevice(),pm==null?0:pm.getCurrentThermalStatus());
        } catch(RuntimeException e) {return 2;}
    }
    private static String stat(String[] fields,int i){if(i>=fields.length)return "";String v=fields[i].trim();return v.equals("NA")||v.equals("Unknown")?"":v;}
    private void runJob(JSONObject j,Engine.Task operation) {
        String id=j.optString("id"),title=j.optString("title");
        File folder=new File(new File(getCacheDir(),"jobs"),id);
        Uri pending=null; String warning=""; boolean originalFallback=false;boolean keepPartial=false;
        final DownloadStats stats=new DownloadStats(SystemClock.elapsedRealtime());
        Future<File> coverFuture=null; File savedCover=null; JSONObject lyrics=null; JSONObject extras=null; JSONObject report=new JSONObject();
        try {
            operation.check();
            if (!folder.mkdirs()&&!folder.isDirectory()) throw new IOException("Could not create temporary download folder.");
            if(folder.getUsableSpace()<32L*1024*1024)throw new IOException("Not enough free storage to start download.");
            update(id,title,"Preparing",-1,true);
            JSONObject o=j.getJSONObject("option");
            boolean social=Social.isOption(o);
            File socialFile=null;
            if(social){
                enterStage(id,title,operation,Pipeline.Stage.DOWNLOAD,"Waiting for download slot");
                update(id,title,"Downloading media",-1,true);
                socialFile=Social.download(this,operation,j.getString("url"),o,folder,(bytes,total)->{
                    stats.sample(o.optString("selector"),bytes,total,0,-1,SystemClock.elapsedRealtime());
                    update(id,title,"Downloading media",total>0?(int)Math.min(100,bytes*100/total):-1,false,stats.speed(),stats.downloaded(),stats.eta());
                });
            }
            List<String> args=new ArrayList<>(Arrays.asList("--newline","--progress","--no-simulate","--no-warnings",
                "--progress-template","download:LD|%(progress._percent_str)s|%(info.vcodec)s|%(progress._speed_str)s|%(progress._downloaded_bytes_str)s|%(progress._eta_str)s|%(progress.downloaded_bytes)s|%(progress.total_bytes,progress.total_bytes_estimate)s|%(progress.speed)s|%(progress.eta)s|%(info.format_id)s","--print","post_process:LD_PROCESS %(id)s",
                "-f",o.getString("selector"),"-o",new File(folder,"media.%(ext)s").getPath()));
            if(o.optString("selector").contains("+")) args.addAll(Arrays.asList("--merge-output-format",o.getString("ext")));
            if(o.getString("mode").equals("extract")) args.add("-x");
            String source=j.getString("url");
            boolean music="music".equals(o.optString("mode"));
            final JSONObject track=music?new JSONObject(o.getJSONObject("track").toString()):null;
            if(music){
                enterStage(id,title,operation,Pipeline.Stage.MATCH,"Waiting for song matching");
                extras=o.optJSONObject("extras");if(extras==null)extras=new JSONObject();
                // Start artwork retrieval alongside audio matching, not after it.
                // Display artwork is independent of the user's embedding preference.
                final boolean saveArtwork=extras.optBoolean("cover",true)||extras.optBoolean("jpg",false);
                if(saveArtwork||!Music.artworkUrl(track.optString("artwork"))){
                    final JSONObject artworkTrack=new JSONObject(track.toString());
                    coverFuture=metadata.submit(()->{
                        File image=Music.cover(this,artworkTrack,folder,operation,url->Transfers.artwork(this,id,url));
                        return saveArtwork?Engine.normalizeCover(image):image;
                    });
                }
                update(id,title,"Finding matching audio",-1,true);
                String manual=o.optString("manualSource");
                if(!manual.isEmpty()){
                    if(!manual.matches("https://www\\.youtube\\.com/watch\\?v=[A-Za-z0-9_-]{11}"))throw new IOException("Invalid manually selected audio source.");
                    Music.enrich(track,operation);source=manual;
                }else source=Music.resolve(this,operation,track,()->update(id,title,"Advanced song matching", -1,true));
                args.addAll(AudioQuality.args(o.optString("quality","mp3-320")));
            }
            final boolean video="video".equals(o.optString("mode"));
            final boolean split=video&&o.optString("selector").contains("+");
            if(!social){
                enterStage(id,title,operation,Pipeline.Stage.DOWNLOAD,"Waiting for download slot");
                update(id,title,video?"Downloading video":"Downloading audio",-1,true);
            }
            int fragments=Math.max(1,Math.min(3,fragmentWorkers()/activeCount()));
            args.addAll(Arrays.asList("--concurrent-fragments",Integer.toString(fragments),"--abort-on-unavailable-fragments"));
            android.util.Log.d("LinkDropTiming","fragment workers="+fragments);
            Engine.Line listener=line -> {
                if(line.startsWith("LD|")) {
                    String[] f=line.split("\\|",-1); int pct=-1;
                    try {pct=Math.max(0,Math.min(100,(int)Double.parseDouble(f[1].replace("%","").trim())));} catch(Exception ignored) {}
                    String phase=!video||f.length>2&&f[2].equals("none")?"Downloading audio":"Downloading video";
                    stats.sample(stat(f,10),DownloadStats.number(stat(f,6)),DownloadStats.number(stat(f,7)),DownloadStats.number(stat(f,8)),DownloadStats.number(stat(f,9)),SystemClock.elapsedRealtime());
                    update(id,title,phase,pct,false,stats.speed().isEmpty()?stat(f,3):stats.speed(),stats.downloaded().isEmpty()?stat(f,4):stats.downloaded(),stats.eta().isEmpty()?stat(f,5):stats.eta());
                } else if (line.contains("LD_PROCESS")||line.startsWith("[Merger]")||line.startsWith("[ExtractAudio]")) {
                    update(id,title,split?"Merging video and audio":"Finishing media",-1,true);
                }
            };
            boolean resumable=!social&&!music&&ResumeFiles.eligible(source,o.optString("selector"),o.optString("mode"));
            boolean resuming=resumable&&ResumeFiles.prepare(folder,source,o.optString("selector"));
            if(resumable)args.add("--continue");
            String fresh=music||resuming?null:Engine.freshInfo(source);
            boolean completed=social;
            if(!completed&&!social&&fresh!=null){
                File info=new File(folder,"lookup.json");
                try {
                    java.nio.file.Files.write(info.toPath(),fresh.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    List<String> cached=new ArrayList<>(args);cached.addAll(Arrays.asList("--load-info-json",info.getPath()));
                    Engine.run(this,operation,cached,listener);completed=true;
                }catch(Exception e){
                    operation.check();Engine.forgetInfo(source);
                    if(!FragmentPolicy.refreshCached(e.getMessage()))throw e;
                    File[] files=folder.listFiles();if(files!=null)for(File partial:files)Engine.remove(partial);
                    update(id,title,"Refreshing formats",-1,true);
                }finally{info.delete();}
            }
            if(!completed){
                args.add("--");args.add(source);
                for(int attempt=0;;attempt++){
                    try{Engine.run(this,operation,args,listener);break;}
                    catch(IOException ex){
                        operation.check();
                        // Network-only retries. Never retry auth, verification, 403 or service limits automatically.
                        if(attempt>=1||ex.getMessage()==null||!ex.getMessage().contains("LD-NETWORK"))throw ex;
                        update(id,title,"Connection interrupted; retrying",-1,true);
                        long wait=2000L<<attempt;
                        for(long delay=0;delay<wait;delay+=250){operation.check();Thread.sleep(250);}
                    }
                }
            }
            operation.check();
            File[] outputs=folder.listFiles(f -> f.isFile()&&f.getName().matches("media\\.[A-Za-z0-9]{1,8}")&&f.length()>0);
            if (!social&&(outputs==null||outputs.length!=1)) throw new IOException("The media file could not be finalized.");
            File file=social?socialFile:outputs[0];
            stats.transferred(file.length(),SystemClock.elapsedRealtime());
            // Release the network stage before waiting for bounded post-processing capacity.
            enterStage(id,title,operation,Pipeline.Stage.FINISH,"Waiting for final processing");
            if(music){
                String quality=o.optString("quality","mp3-320");
                update(id,title,"Preparing audio quality",-1,true);
                MusicFinalize.Result converted=MusicFinalize.finish(file,AudioQuality.extension(quality)!=null,
                    sourceFile->Engine.convertMusic(this,operation,sourceFile,quality),operation::check);
                file=converted.file;originalFallback=converted.fallback;
                if(originalFallback)warning="Requested conversion unavailable; saved downloaded audio in its available format. ";
                update(id,title,"Adding song information",-1,true);
                if(extras.optBoolean("lyrics",true)||extras.optBoolean("lrc",true)||extras.optBoolean("txt",false)){
                    update(id,title,"Finding lyrics",-1,true);
                    try{while(!lyricsSlots.tryAcquire(250,TimeUnit.MILLISECONDS))operation.check();try{operation.check();lyrics=Lyrics.lookup(this,operation,outputs[0],track,extras.optBoolean("lrc",true),source);}finally{lyricsSlots.release();}}catch(Exception ex){operation.check();report.put("lyricsError",ex.getMessage()==null?"Lookup failed":ex.getMessage());}
                    if(lyrics==null){warning+="Lyrics unavailable. ";report.put("lyrics","unavailable");}
                    else {
                        report.put("lyricsSource",lyrics.optString("source"));
                        report.put("lyrics","found");
                        if(extras.optBoolean("lyrics",true)&&!lyrics.optString("plain").isEmpty()){
                            track.put("lyrics",lyrics.optString("plain"));
                            if(!lyrics.optString("synced").isEmpty())track.put("syncedLyrics",lyrics.optString("synced"));
                        }
                        if(extras.optBoolean("lrc",true)&&lyrics.optString("synced").isEmpty())warning+="Synced lyrics unavailable. ";
                        if(extras.optBoolean("txt",false)&&lyrics.optString("plain").isEmpty())warning+="Plain lyrics unavailable. ";
                    }
                }
                if(coverFuture!=null)try{savedCover=coverFuture.get(35,TimeUnit.SECONDS);}catch(Exception ex){operation.check();coverFuture.cancel(true);}
                final File cover=extras.optBoolean("cover",true)?savedCover:null;
                update(id,title,"Embedding album artwork",-1,true,stats.speed(),stats.downloaded(),"Processing");
                JSONObject basic=new JSONObject(track.toString());basic.remove("lyrics");basic.remove("syncedLyrics");
                MusicFinalize.Result tagged=MusicFinalize.tag(file,cover,
                    (sourceFile,image)->Engine.tagMusic(this,operation,sourceFile,image,basic),operation::check);
                file=tagged.file;
                if(tagged.fallback)warning+="Song metadata could not be embedded. ";
                else if(extras.optBoolean("cover",true)&&tagged.coverMissing)warning+=cover==null?"Spotify cover artwork unavailable. ":"Cover was retrieved but embedding failed. ";
                report.put("cover",extras.optBoolean("cover",true)?(cover!=null&&!tagged.coverMissing&&!tagged.fallback?"embedded":"unavailable"):"skipped");
                update(id,title,"Embedding lyrics",-1,true);
                if(track.has("lyrics")){
                    try{
                        File candidate=Engine.embedLyrics(this,operation,file,track);
                        file=candidate;
                        report.put("embeddedLyrics","verified");
                    }catch(Exception ex){operation.check();report.put("embeddedLyrics","failed");report.put("embedError","Direct lyrics writing or read-back failed. Saved separate lyrics when available.");warning+="Lyrics not verified inside audio; separate lyrics file may be available. ";}
                }else report.put("embeddedLyrics",extras.optBoolean("lyrics",true)?"unavailable":"skipped");
                update(id,title,"Verifying saved metadata",-1,true);
                if("verified".equals(report.optString("embeddedLyrics"))){
                    try{JSONObject verified=Engine.localLyricsInfo(this,operation,file);if(!Engine.lyricsMatch(track.optString("lyrics"),verified.optString("plain")))throw new IOException("Read-back mismatch");}
                    catch(Exception ex){operation.check();report.put("embeddedLyrics","unverified");warning+="Could not verify embedded lyrics. ";}
                }
                if(extras.optBoolean("jpg",false)&&savedCover==null)warning+="Separate artwork unavailable. ";
            }
            String ext=file.getName().substring(file.getName().lastIndexOf('.')+1);
            String mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            boolean image=social&&(o.optString("mode").equals("socialPhoto")||o.optString("mode").equals("socialGif"));
            boolean audio=social?o.optString("mode").equals("socialAudio"):!o.getString("mode").equals("video");
            if (audio && ext.equals("webm")) mime="audio/webm";
            if (mime==null || audio && !mime.startsWith("audio/")) mime=image?(ext.equals("jpg")?"image/jpeg":"image/"+ext):audio?(ext.equals("m4a")?"audio/mp4":"audio/"+ext):"video/"+ext;
            String safe=title.replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|]","_").trim();
            if(safe.isEmpty()) safe="YouTube";
            if(safe.length()>90) safe=safe.substring(0,safe.offsetByCodePoints(0,Math.min(75,safe.codePointCount(0,safe.length()))));
            ContentValues values=new ContentValues();
            String stem=safe+" ("+(originalFallback?"Source audio":o.getString("label").replace(" · "," "))+")";
            values.put(MediaStore.Downloads.DISPLAY_NAME,stem+"."+ext);
            values.put(MediaStore.Downloads.MIME_TYPE,mime);
            values.put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/Linkdrop");
            values.put(MediaStore.Downloads.IS_PENDING,1);
            pending=getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
            if(pending==null) throw new IOException("Could not create the file in Downloads.");
            Transfers.uri(this,id,pending);
            update(id,title,"Saving to Downloads",-1,true);
            try(InputStream in=new FileInputStream(file); OutputStream out=getContentResolver().openOutputStream(pending)) {
                if(out==null) throw new IOException("Could not write to Downloads.");
                byte[] buf=new byte[131072]; int len;
                while ((len=in.read(buf))!=-1) {operation.check(); out.write(buf,0,len);}
            }
            synchronized(this) {
                operation.check(); values.clear(); values.put(MediaStore.Downloads.IS_PENDING,0);
                if(getContentResolver().update(pending,values,null,null)!=1) throw new IOException("Could not publish the download.");
                String actualName=stem;
                try(android.database.Cursor cursor=getContentResolver().query(pending,new String[]{MediaStore.Downloads.DISPLAY_NAME},null,null,null)){
                    if(cursor!=null&&cursor.moveToFirst()){String name=cursor.getString(0);int dot=name.lastIndexOf('.');if(dot>0)actualName=name.substring(0,dot);}
                }catch(Exception ignored){}
                pending=null;
                stem=actualName;
            }
            if((social||SocialUrl.supported(j.optString("url")))&&!o.optString("caption").isEmpty())try{saveAsset(stem+".txt","text/plain",o.optString("caption").getBytes(java.nio.charset.StandardCharsets.UTF_8));}catch(Exception ex){warning+="Caption could not be saved. ";}
            // Audio is already safely committed. Independently save each optional file.
            if(music&&extras!=null){
                if(lyrics!=null){
                    if(extras.optBoolean("lrc",true)&&!lyrics.optString("synced").isEmpty()){
                        try{saveAsset(stem+".lrc","text/plain",lyrics.optString("synced").getBytes(java.nio.charset.StandardCharsets.UTF_8));report.put("lrc","saved");}
                        catch(Exception ex){report.put("lrc","failed");warning+="Synced lyrics file could not be saved. ";}
                    }else report.put("lrc",extras.optBoolean("lrc",true)?"unavailable":"skipped");
                    // Plain sidecar is a compatibility fallback if synced lyrics are unavailable.
                    if((extras.optBoolean("txt",false)||extras.optBoolean("lrc",true)&&lyrics.optString("synced").isEmpty()||("failed".equals(report.optString("embeddedLyrics"))||"unverified".equals(report.optString("embeddedLyrics"))))&&!lyrics.optString("plain").isEmpty()){
                        try{saveAsset(stem+".txt","text/plain",lyrics.optString("plain").getBytes(java.nio.charset.StandardCharsets.UTF_8));report.put("txt","saved");}
                        catch(Exception ex){report.put("txt","failed");warning+="Plain lyrics file could not be saved. ";}
                    }else report.put("txt","skipped");
                }else{report.put("lrc",extras.optBoolean("lrc",true)?"unavailable":"skipped");report.put("txt",extras.optBoolean("txt",false)?"unavailable":"skipped");}
                if(savedCover!=null&&extras.optBoolean("jpg",false)){
                    try{saveAsset(stem+".jpg","image/jpeg",java.nio.file.Files.readAllBytes(savedCover.toPath()));report.put("jpg","saved");}
                    catch(Exception ex){report.put("jpg","failed");warning+="Separate artwork could not be saved. ";}
                }
            }
            Transfers.summary(this,id,Video.obj("speed",stats.average(),"downloaded",DownloadStats.size(file.length()),"eta",stats.elapsed(SystemClock.elapsedRealtime())));
            Transfers.assets(this,id,report);
            if(music&&o.optString("manualSource").isEmpty())Music.rememberDownloaded(this,track,source);
            Transfers.state(this,id,"done",warning.trim());
            try{completion(id,title,audio);}catch(RuntimeException ignored){/* Notification failure cannot invalidate a saved download. */}
        } catch(Exception e) {
            synchronized(this) {
                if("active".equals(j.optString("state"))){
                    String reason=e.getMessage()==null?"Download interrupted. Try again.":e.getMessage();
                    if(e instanceof Music.MatchMiss)Transfers.matchSuggestions(this,id,((Music.MatchMiss)e).candidates);
                    JSONObject failedOption=j.optJSONObject("option");
                    if(failedOption!=null&&"music".equals(failedOption.optString("mode"))&&(reason.contains("(LD-UNAVAILABLE)")||reason.contains("(LD-FORMAT)"))){
                        Music.forgetMatch(this,failedOption.optJSONObject("track"));
                    }
                    keepPartial=stopping||reason.contains("(LD-NETWORK)");
                    Transfers.state(this,id,stopping?"queued":"failed",stopping?"Interrupted; will restart when Linkdrop opens.":reason);
                    // A real server rate limit is not a reason to hammer the rest of a batch.
                    // No timer or automatic retry; the user can explicitly retry later.
                    if(!stopping&&RequestGate.requiresUserRetry(reason))stopPendingAfterRateLimit(id);
                }
            }
        } finally {
            // Cancellation interrupts the worker to unblock waits; clear that flag before cleanup.
            Thread.interrupted();
            if(pending!=null) {
                try {getContentResolver().delete(pending,null,null);} catch(Exception ignored) {}
                Transfers.uri(this,id,null);
            }
            if(coverFuture!=null&&!coverFuture.isDone())coverFuture.cancel(true);
            if(!keepPartial||!ResumeFiles.retain(folder))Engine.remove(folder);
        }
    }
    private void saveAsset(String name,String mime,byte[] bytes)throws IOException{
        ContentValues v=new ContentValues();v.put(MediaStore.Downloads.DISPLAY_NAME,name);v.put(MediaStore.Downloads.MIME_TYPE,mime);v.put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/Linkdrop");v.put(MediaStore.Downloads.IS_PENDING,1);
        Uri uri=getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,v);if(uri==null)throw new IOException("Cannot create optional file");
        boolean saved=false;
        try{try(OutputStream out=getContentResolver().openOutputStream(uri)){if(out==null)throw new IOException("Cannot write optional file");out.write(bytes);}
            v.clear();v.put(MediaStore.Downloads.IS_PENDING,0);saved=getContentResolver().update(uri,v,null,null)==1;if(!saved)throw new IOException("Cannot publish optional file");
        }finally{if(!saved)getContentResolver().delete(uri,null,null);}
    }
    private synchronized void stopTasks(){stopping=true;for(Engine.Task t:active.values())t.cancel();}
    @Override public void onTimeout(int startId,int fgsType) {stopTasks();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
    @Override public void onDestroy(){stopTasks();worker.shutdownNow();metadata.shutdownNow();super.onDestroy();}
    @Override public IBinder onBind(Intent intent){return null;}
}
