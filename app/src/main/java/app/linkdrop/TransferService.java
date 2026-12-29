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
    private final ConnectionBudget connections=new ConnectionBudget();
    private final Set<String> directRateLimits=new HashSet<>();
    private final Set<String> networkStarted=new HashSet<>();
    private final ExecutorService metadata=Executors.newFixedThreadPool(3);
    private final Semaphore lyricsSlots=new Semaphore(3,true);
    private final Map<String,Engine.Task> active=new LinkedHashMap<>();
    private volatile boolean stopping;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable reevaluate=this::schedule;
    private android.net.ConnectivityManager connectivity;
    private final android.net.ConnectivityManager.NetworkCallback networkChanges=new android.net.ConnectivityManager.NetworkCallback(){
        @Override public void onCapabilitiesChanged(android.net.Network network,android.net.NetworkCapabilities caps){main.post(reevaluate);}
        @Override public void onLost(android.net.Network network){main.post(reevaluate);}
    };
    private static final int NOTIFY=51;
    private static final String CHANNEL="transfers", COMPLETE="download-complete";
    private int lastStart;
    private long lastNotification;

    @Override public void onCreate() {
        super.onCreate();
        Transfers.init(this);
        connectivity=getSystemService(android.net.ConnectivityManager.class);
        if(connectivity!=null)try{connectivity.registerDefaultNetworkCallback(networkChanges);}catch(RuntimeException ignored){}
        NotificationChannel ch=new NotificationChannel(CHANNEL,"Downloads",NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(COMPLETE,"Completed downloads",NotificationManager.IMPORTANCE_DEFAULT));
    }
    private PendingIntent pending(Intent i,int n,boolean service) {
        int flags=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
        return service?PendingIntent.getService(this,n,i,flags):PendingIntent.getActivity(this,n,i,flags);
    }
    private Notification notice(String title,String text,int pct) {return notice(title,text,pct,null);}
    private Notification notice(String title,String text,int pct,String id) {
        Intent open=new Intent(this,MainActivity.class).setAction("app.linkdrop.DOWNLOADS").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Notification.Builder b=new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.notify).setContentTitle(title)
            .setContentText(text).setOnlyAlertOnce(true).setOngoing(true).setContentIntent(pending(open,1,false))
            .setProgress(100,Math.max(0,pct),pct<0).setColor(0xff31584c);
        // Individual cancellation is handled in the persistent download list.
        if(id!=null)b.addAction(control(this,id,"pause"));
        return b.build();
    }
    static Notification.Action control(Context ctx,String id,String action){
        Intent i=new Intent(ctx,TransferService.class).setAction(action).setIdentifier(id).putExtra("id",id);
        PendingIntent pi=PendingIntent.getForegroundService(ctx,0,i,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder((android.graphics.drawable.Icon)null,"pause".equals(action)?"Pause":"Resume",pi).build();
    }
    static void paused(Context ctx,String id){
        try{
            NotificationManager nm=ctx.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,"Downloads",NotificationManager.IMPORTANCE_LOW));
            nm.notify(id,53,new Notification.Builder(ctx,CHANNEL).setSmallIcon(R.drawable.notify)
                .setContentTitle("Download paused").setContentText(Transfers.get(id).optString("title"))
                .addAction(control(ctx,id,"resume")).build());
        }catch(RuntimeException ignored){}
    }
    private void completion(String id,String title,String fileType){
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return;
        Intent open=new Intent(this,MainActivity.class).setAction("app.linkdrop.DOWNLOADS").putExtra("jobId",id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Notification n=new Notification.Builder(this,COMPLETE).setSmallIcon(R.drawable.notify).setContentTitle("Download complete")
            .setContentText(title).setStyle(new Notification.BigTextStyle().bigText(title+" · "+fileType+" saved to Downloads/Linkdrop"))
            .setAutoCancel(true).setContentIntent(pending(open,id.hashCode(),false)).setColor(0xff31584c).build();
        getSystemService(NotificationManager.class).notify(id,52,n);
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        lastStart=startId;
        DownloadReadyJob.foreground(true);
        startForeground(NOTIFY,notice("Linkdrop","Preparing downloads",-1),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if(intent!=null&&"cancel".equals(intent.getAction()))cancel(intent.getStringExtra("id"));
        if(intent!=null&&"resume".equals(intent.getAction())){
            String id=intent.getStringExtra("id");
            Transfers.resumeDirect(this,id);
            getSystemService(NotificationManager.class).cancel(id,53);
        }
        if(intent!=null&&"pause".equals(intent.getAction()))pauseDirect(intent.getStringExtra("id"));
        schedule();
        return START_STICKY;
    }
    private synchronized void cancel(String id) {
        JSONObject j=id==null?null:Transfers.get(id);if(j==null)return;
        String state=j.optString("state");
        boolean direct=DirectDownload.isJob(j);
        if(!state.equals("active")&&!state.equals("queued")&&!(direct&&(state.equals("paused")||state.equals("pausing"))))return;
        if(!j.optString("uri").isEmpty()){
            try(android.database.Cursor c=getContentResolver().query(Uri.parse(j.optString("uri")),new String[]{MediaStore.Downloads.IS_PENDING},null,null,null)){
                if(c!=null&&c.moveToFirst()&&c.getInt(0)==0)return;
            }catch(Exception ignored){}
        }
        Engine.Task t=active.get(id);
        if(t==null&&DownloadReadyJob.stopTransfer(this,id,false))return;
        if(t==null){Transfers.state(this,id,"canceled","Download canceled.");Engine.remove(direct?DirectDownload.directory(this,id):new File(new File(getCacheDir(),"jobs"),id));return;}
        Transfers.state(this,id,"canceling","Stopping download and removing unfinished files…");
        t.cancel();
    }
    private synchronized void pauseDirect(String id){
        JSONObject job=id==null?null:Transfers.get(id);
        if(!DirectDownload.isJob(job))return;
        String state=job.optString("state");
        Engine.Task task=active.get(id);
        if("queued".equals(state)){Transfers.state(this,id,"paused","Download paused.");return;}
        if(task==null){DownloadReadyJob.stopTransfer(this,id,true);return;}
        if(!"active".equals(state))return;
        Transfers.state(this,id,"pausing","Pausing download…");
        task.cancel();
    }
    private int slots(){
        int preferred=getSharedPreferences("settings",0).getInt("parallel",5);
        PowerManager pm=getSystemService(PowerManager.class);ActivityManager am=getSystemService(ActivityManager.class);
        int kbps=0;
        try{
            android.net.ConnectivityManager cm=getSystemService(android.net.ConnectivityManager.class);
            android.net.Network network=cm==null?null:cm.getActiveNetwork();
            android.net.NetworkCapabilities caps=network==null?null:cm.getNetworkCapabilities(network);
            kbps=caps==null?0:caps.getLinkDownstreamBandwidthKbps();
        }catch(RuntimeException ignored){}
        return TurboPolicy.jobLimit(preferred,kbps,pm!=null&&pm.isPowerSaveMode(),am!=null&&am.isLowRamDevice(),pm==null?0:pm.getCurrentThermalStatus());
    }
    private synchronized void schedule(){
        if(stopping||lastStart==0)return;
        main.removeCallbacks(reevaluate);
        if(DownloadReadyJob.hasWorkers()){main.postDelayed(reevaluate,400);return;}
        boolean wifi=DownloadReadyJob.wifi(this)!=null;
        while(active.size()<Pipeline.capacity(slots())){
            JSONObject j=Transfers.claim(this,active.keySet(),wifi);if(j==null)break;
            String id=j.optString("id");Engine.Task operation=new Engine.Task();pipeline.register(id);active.put(id,operation);
            worker.submit(()->{operation.bindRunner();try{runJob(j,operation);}finally{
                operation.unbindRunner();pipeline.remove(id);Thread.interrupted();
                main.post(()->{synchronized(this){active.remove(id);networkStarted.remove(id);if("canceling".equals(j.optString("state")))Transfers.state(this,id,"canceled","Download canceled.");schedule();}});
            }});
        }
        if(active.isEmpty()){
            DownloadReadyJob.foreground(false);
            DownloadReadyJob.schedule(this);
            stopForeground(STOP_FOREGROUND_REMOVE);stopSelf(lastStart);
        }else{
            long wake=Transfers.directWakeTime(false);
            if(wifi)wake=Math.min(wake,Transfers.directWakeTime(true));
            long delay=wake-System.currentTimeMillis();
            if(wake!=Long.MAX_VALUE&&delay>0)main.postDelayed(reevaluate,delay);
        }
    }
    private synchronized void update(String id,String title,String stage,int pct,boolean force){update(id,title,stage,pct,force,"","","");}
    private synchronized void update(String id,String title,String stage,int pct,boolean force,String speed,String downloaded,String eta) {
        JSONObject job=Transfers.get(id);if(job==null||!"active".equals(job.optString("state"))||stopping)return;
        Transfers.progress(id,pct,stage,speed,downloaded,eta);
        long now=SystemClock.elapsedRealtime();
        if(force||now-lastNotification>900){
            lastNotification=now;
            int count=active.size();
            getSystemService(NotificationManager.class).notify(NOTIFY,notice(count>1?"Linkdrop · "+count+" downloads":title,stage+(pct<0?"":" · "+pct+"%")+(speed.isEmpty()?"":" · "+speed)+(eta.isEmpty()?"":" · "+eta),count>1?-1:pct,count==1&&DirectDownload.isJob(job)&&stage.startsWith("Downloading")?id:null));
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
        for(String id:pipeline.blockPending(id->!DirectDownload.isJob(Transfers.get(id)),networkStarted::contains)){
            if(id.equals(current))continue;
            JSONObject job=Transfers.get(id);Engine.Task task=active.get(id);
            if(job!=null&&task!=null&&"active".equals(job.optString("state"))){
                Transfers.state(this,id,"failed","Provider is limiting requests. Download not attempted; retry later. (LD-RATE)");
                task.cancel();
            }
        }
    }
    private int networkConnections(boolean fragments) {
        try {
            android.net.ConnectivityManager cm=getSystemService(android.net.ConnectivityManager.class);
            android.net.Network network=cm==null?null:cm.getActiveNetwork();
            android.net.NetworkCapabilities caps=network==null?null:cm.getNetworkCapabilities(network);
            boolean unmetered=caps!=null&&caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
            int kbps=caps==null?0:caps.getLinkDownstreamBandwidthKbps();
            PowerManager pm=getSystemService(PowerManager.class);
            ActivityManager am=getSystemService(ActivityManager.class);
            boolean saver=getSharedPreferences("settings",0).getInt("parallel",5)==1||(pm!=null&&pm.isPowerSaveMode()), lowRam=am!=null&&am.isLowRamDevice();
            int thermal=pm==null?0:pm.getCurrentThermalStatus();
            boolean fastMobile=getSharedPreferences("settings",0).getBoolean("fastMetered",false);
            int policyBandwidth=!unmetered&&!fastMobile?Math.min(kbps,49999):kbps;
            return fragments?FragmentPolicy.workers(unmetered,policyBandwidth,saver,lowRam,thermal)
                :TurboPolicy.connectionCap(unmetered,policyBandwidth,saver,lowRam,thermal);
        } catch(RuntimeException e) {return 2;}
    }
    private int reserveConnections(String id,int requested,Engine.Task task)throws Exception{
        while(true){
            task.check();
            connections.limit(networkConnections(false));
            int granted=connections.acquire(id,requested);
            if(granted>0){
                synchronized(this){
                    task.check();
                    if(pipeline.blocked(id))throw new IOException("Download not attempted after service rate limit. Retry later. (LD-RATE)");
                    networkStarted.add(id);
                }
                return granted;
            }
            Thread.sleep(150);
        }
    }
    private void runDirect(JSONObject job,Engine.Task operation){
        String id=job.optString("id"),title=job.optString("title");
        String host=job.optString("channel").toLowerCase(Locale.ROOT);
        File folder=DirectDownload.directory(this,id);
        boolean preserve=false;
        DownloadStats stats=new DownloadStats(SystemClock.elapsedRealtime());
        try{
            enterStage(id,title,operation,Pipeline.Stage.DOWNLOAD,"Waiting for download slot");
            JSONObject option=job.getJSONObject("option");
            int desired=Engine.hasAria(this)&&option.optInt("limitKib")==0?Math.max(1,TurboPolicy.MAX_CONNECTIONS/activeCount()):1;
            int budget=reserveConnections(id,desired,operation);
            synchronized(this){
                if(directRateLimits.contains(host))throw new IOException(DirectDownload.failure("rate"));
            }
            if(!folder.mkdirs()&&!folder.isDirectory())throw new IOException("Could not create the download folder.");
            update(id,title,"Downloading file",-1,true);
            android.net.Network wifi=DirectDownload.wifiOnly(job)?DownloadReadyJob.wifi(this):null;
            if(DirectDownload.wifiOnly(job)&&wifi==null)throw new IOException(DirectDownload.failure("wifi"));
            long network=wifi==null?0:wifi.getNetworkHandle();
            JSONObject result=Engine.downloadDirect(this,operation,job.getString("url"),folder,
                    option.optString("sha256"),option.optInt("limitKib")*1024,budget,network,(bytes,total,engine)->{
                stats.restore(bytes);
                stats.sample("direct",bytes,total,0,-1,SystemClock.elapsedRealtime());
                update(id,title,"Downloading file · "+engine,total>0?(int)Math.min(100,bytes*100.0/total):-1,
                        false,stats.speed(),stats.downloaded(),stats.eta());
            });
            connections.release(id);
            File file=new File(folder,"data.part");
            if(!file.isFile())throw new IOException("The downloaded file could not be finalized.");
            stats.transferred(file.length(),SystemClock.elapsedRealtime());
            enterStage(id,title,operation,Pipeline.Stage.FINISH,"Waiting to save file");
            update(id,title,"Saving to Downloads",-1,true);
            String filename=DirectDownload.save(this,job,operation,file,result,stats);
            try{completion(id,filename,"File");}catch(RuntimeException ignored){}
        }catch(Exception ex){
            synchronized(this){
                String state=job.optString("state");
                if("pausing".equals(state)){
                    preserve=true;
                    Transfers.state(this,id,"paused","Download paused. It will resume if the server supports it.");
                    paused(this,id);
                }else if("active".equals(state)){
                    String reason=ex instanceof IOException&&ex.getMessage()!=null?ex.getMessage():"File download interrupted.";
                    boolean waitWifi=DirectDownload.wifiOnly(job)&&DownloadReadyJob.wifi(this)==null;
                    preserve=stopping||waitWifi||reason.contains("(LD-NETWORK)");
                    Transfers.state(this,id,stopping||waitWifi?"queued":"failed",
                        waitWifi?"Waiting for Wi-Fi.":stopping?"Interrupted; will continue if supported.":reason);
                    if(reason.contains("(LD-RATE)"))directRateLimits.add(host);
                }
            }
        }finally{
            connections.release(id);
            Thread.interrupted();
            if(!preserve||!DirectDownload.hasPartial(folder))Engine.remove(folder);
        }
    }
    private static String stat(String[] fields,int i){if(i>=fields.length)return "";String v=fields[i].trim();return v.equals("NA")||v.equals("Unknown")?"":v;}
    /** Parallel exact-format transfers share one lease. Each child owns its own files/processes.
     * A failed child cancels its sibling; join both before releasing resources or propagating failure. */
    private File[] downloadSplit(Engine.Task parent,File folder,String raw,JSONObject[] formats,int granted,
                                 String id,String title,DownloadStats stats)throws Exception{
        long v=formats[0].getLong("media_size"),a=formats[1].getLong("media_size");
        if(v<0||a<0||v>Long.MAX_VALUE-a)throw new IOException("Invalid stream sizes.");
        long known=v+a;
        if(known>(Long.MAX_VALUE-32*TurboPolicy.MIB)/2||folder.getUsableSpace()<2*known+32*TurboPolicy.MIB)
            throw new IOException("Not enough free storage for video, audio and merged output.");
        boolean parallel=granted>=2;
        int audioConnections=1,videoConnections=parallel?StreamBudget.video(granted,v):1;
        int[] allocations={videoConnections,audioConnections};
        int videoCeiling=parallel?Math.min(granted,v>0?TurboPolicy.fileCap(v,true):TurboPolicy.MAX_CONNECTIONS):1;
        boolean handoff=videoCeiling>videoConnections;
        File videoFolder=new File(folder,"video-stream");
        if(!videoFolder.mkdirs()&&!videoFolder.isDirectory())throw new IOException("Could not create video folder.");
        File handoffFile=new File(videoFolder,"audio-finished");
        java.nio.file.Files.deleteIfExists(handoffFile.toPath());
        long[] bytes={0,0},sizes={v,a};boolean[] finished={false,false};
        String[] engines={"pending","pending"};
        Engine.Task[] tasks={parent.child(),parent.child()};
        ExecutorService pool=Executors.newFixedThreadPool(parallel?2:1);
        CompletionService<Integer> done=new ExecutorCompletionService<>(pool);
        File[] files=new File[2];
        try{
            for(int n=0;n<2;n++){
                final int i=n;
                done.submit(()->{
                    tasks[i].bindRunner();
                    try{
                        files[i]=Engine.exactStream(this,tasks[i],new File(folder,i==0?"video-stream":"audio-stream"),raw,formats[i],allocations[i],i==0,i==0?videoCeiling:allocations[i],(count,expected,engine)->{
                            synchronized(bytes){
                                boolean restart=count==0&&bytes[i]>0&&engine.startsWith("yt-dlp")&&!engines[i].startsWith("yt-dlp");
                                if(expected>0)sizes[i]=expected;
                                long observed=Math.max(0,count);if(sizes[i]>0)observed=Math.min(observed,sizes[i]);
                                bytes[i]=restart?0:Math.max(bytes[i],observed);engines[i]=engine;
                                stats.engine(i==0?"video":"audio",engine);
                                if(restart)stats.restartProgress();
                                long sum=bytes[0]+bytes[1],total=sizes[0]>0&&sizes[1]>0&&sizes[0]<=Long.MAX_VALUE-sizes[1]?sizes[0]+sizes[1]:0;
                                stats.sample("combined streams",sum,total,0,-1,SystemClock.elapsedRealtime());
                                update(id,title,"Video: "+engines[0]+" · Audio: "+engines[1],
                                    total>0?(int)Math.min(99,sum*100.0/total):-1,false,stats.speed(),stats.downloaded(),stats.eta());
                            }
                        });
                        synchronized(bytes){
                            sizes[i]=bytes[i]=files[i].length();finished[i]=true;
                            if(parallel){
                                if(i==1&&handoff&&!finished[0]){
                                    try{java.nio.file.Files.createFile(handoffFile.toPath());}
                                    catch(IOException e){android.util.Log.w("LinkDropTiming","Audio slot handoff marker unavailable");}
                                }else if(finished[0])connections.shrink(id,finished[1]?0:audioConnections);
                                else connections.shrink(id,videoConnections);
                            }
                        }
                        return i;
                    }finally{tasks[i].unbindRunner();}
                });
            }
            for(int i=0;i<2;i++){parent.check();done.take().get();}
            parent.check();long total=Math.addExact(files[0].length(),files[1].length());
            if(total>Long.MAX_VALUE-32*TurboPolicy.MIB||folder.getUsableSpace()<total+32*TurboPolicy.MIB)
                throw new IOException("Not enough free storage to merge the downloaded streams.");
            stats.sample("combined streams",total,total,0,0,SystemClock.elapsedRealtime());return files;
        }catch(ExecutionException e){
            Throwable cause=e.getCause();if(cause instanceof Exception)throw (Exception)cause;throw new IOException("Parallel stream worker failed.",cause);
        }finally{
            for(Engine.Task child:tasks)child.cancel();
            pool.shutdownNow();
            boolean interrupted=Thread.interrupted();
            // Child processes are forcibly stopped by Task.cancel; wait for cleanup before deleting files.
            while(!pool.isTerminated()){try{pool.awaitTermination(250,TimeUnit.MILLISECONDS);}catch(InterruptedException e){interrupted=true;}}
            for(Engine.Task child:tasks)parent.releaseChild(child);
            if(interrupted)Thread.currentThread().interrupt();
        }
    }
    private void runJob(JSONObject j,Engine.Task operation) {
        if(DirectDownload.isJob(j)){runDirect(j,operation);return;}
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
                reserveConnections(id,1,operation);
                update(id,title,"Downloading media",-1,true);
                socialFile=Social.download(this,operation,j.getString("url"),o,folder,(bytes,total)->{
                    stats.sample(o.optString("selector"),bytes,total,0,-1,SystemClock.elapsedRealtime());
                    update(id,title,"Downloading media",total>0?(int)Math.min(100,bytes*100/total):-1,false,stats.speed(),stats.downloaded(),stats.eta());
                });
                connections.release(id);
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
            boolean resumable=!social&&!music&&ResumeFiles.eligible(source,o.optString("selector"),o.optString("mode"));
            boolean resuming=resumable&&ResumeFiles.prepare(folder,source,o.optString("selector"));
            String fresh=music||resuming?null:Engine.freshInfo(source);
            String expectedExt=o.optString("ext");
            boolean preferVideo=video&&!social&&!music&&!resuming&&Engine.hasPreferredVideoTransport(this);
            if(preferVideo&&fresh==null){
                update(id,title,"Refreshing download formats",-1,true);
                fresh=Engine.lookup(this,operation,Arrays.asList("--dump-single-json","--skip-download","--",source));
                Engine.rememberInfo(source,fresh);
            }
            JSONObject exact=!social&&!music&&!split&&(video?preferVideo:"audio".equals(o.optString("mode"))&&Engine.hasAria(this))
                ? (video?Engine.preferredVideoFormat(fresh,o.optString("selector"),expectedExt):Engine.ariaMediaFormat(fresh,o.optString("selector"),expectedExt)):null;
            JSONObject[] pair=preferVideo&&split?Engine.splitMediaFormats(fresh,o.optString("selector"),expectedExt):null;
            int target=Math.max(1,networkConnections(true)/activeCount());
            int fair=StreamBudget.share(networkConnections(false),activeCount());
            int requested=pair!=null?Math.min(fair,Math.max(target,1+(pair[0].optLong("media_size")>0?TurboPolicy.fileCap(pair[0].optLong("media_size"),true):TurboPolicy.MAX_CONNECTIONS))):exact==null?Math.min(fair,target):Math.min(fair,Math.max(target,TurboPolicy.fileCap(exact.optLong("media_size"),true)));
            int granted=social?1:reserveConnections(id,requested,operation);
            int fragments=Math.min(granted,target);
            String initialRouteNote=video?(resuming?"resuming existing transfer":!Engine.hasPreferredVideoTransport(this)?"preferred engine unavailable":split&&pair==null?"split formats not eligible":!split&&exact==null?MediaFormatPolicy.rejection(fresh,o.optString("selector"),expectedExt):""):"";
            final String[] routeNote={initialRouteNote};
            android.util.Log.i("LinkDropTiming","media route: "+(routeNote[0].isEmpty()?"eligible or native audio":routeNote[0])+"; budget="+granted);
            args.addAll(Arrays.asList("--concurrent-fragments",Integer.toString(fragments),"--abort-on-unavailable-fragments"));
            android.util.Log.d("LinkDropTiming","fragment workers="+fragments);
            Engine.Line listener=line -> {
                if(line.startsWith("LD|")) {
                    String[] f=line.split("\\|",-1); int pct=-1;
                    try {pct=Math.max(0,Math.min(100,(int)Double.parseDouble(f[1].replace("%","").trim())));} catch(Exception ignored) {}
                    String phase=(!video||f.length>2&&f[2].equals("none")?"Downloading audio":"Downloading video")+" · yt-dlp · up to "+fragments+" fragment workers"+(routeNote[0].isEmpty()?"":" · "+routeNote[0]);
                    stats.engine(video&&!(f.length>2&&f[2].equals("none"))?"video":"audio","yt-dlp");
                    stats.sample(stat(f,10),DownloadStats.number(stat(f,6)),DownloadStats.number(stat(f,7)),DownloadStats.number(stat(f,8)),DownloadStats.number(stat(f,9)),SystemClock.elapsedRealtime());
                    update(id,title,phase,pct,false,stats.speed().isEmpty()?stat(f,3):stats.speed(),stats.downloaded().isEmpty()?stat(f,4):stats.downloaded(),stats.eta().isEmpty()?stat(f,5):stats.eta());
                } else if (line.contains("LD_PROCESS")||line.startsWith("[Merger]")||line.startsWith("[ExtractAudio]")) {
                    update(id,title,split?"Merging video and audio":"Finishing media",-1,true);
                }
            };
            if(resumable)args.add("--continue");
            boolean completed=social;
            File[] splitFiles=null;
            if(pair!=null){
                try{
                    splitFiles=downloadSplit(operation,folder,fresh,pair,granted,id,title,stats);
                    completed=true;
                }catch(Exception e){
                    operation.check();
                    if(!FragmentPolicy.refreshCached(e.getMessage()))throw e;
                    Engine.forgetInfo(source);fresh=null;
                    Engine.remove(new File(folder,"video-stream"));Engine.remove(new File(folder,"audio-stream"));
                    stats.restartProgress();update(id,title,"Refreshing formats",-1,true);
                }
            }
            if(!completed&&exact!=null&&(video||granted>1)&&Engine.downloadAcceleratedMedia(this,operation,folder,exact,granted,(bytes,total,engine)->{
                if(engine.startsWith("yt-dlp")){routeNote[0]=engine;stats.restartProgress();}
                stats.engine(video?"video":"audio",engine);
                stats.sample("aria media",bytes,total,0,-1,SystemClock.elapsedRealtime());
                update(id,title,(video?"Downloading video":"Downloading audio")+" · "+engine,
                    total>0?(int)Math.min(100,bytes*100.0/total):-1,false,stats.speed(),stats.downloaded(),stats.eta());
            })){
                java.nio.file.Files.move(new File(folder,"data.part").toPath(),new File(folder,"media."+expectedExt).toPath());
                completed=true;
            }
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
                        if(attempt>=3||ex.getMessage()==null||!ex.getMessage().contains("LD-NETWORK"))throw ex;
                        update(id,title,"Connection interrupted; retrying",-1,true);
                        Engine.forgetInfo(source);
                        long wait=3000L<<(2*attempt);
                        for(long delay=0;delay<wait;delay+=250){operation.check();Thread.sleep(250);}
                    }
                }
            }
            connections.release(id);
            operation.check();
            File[] outputs=folder.listFiles(f -> f.isFile()&&f.getName().matches("media\\.[A-Za-z0-9]{1,8}")&&f.length()>0);
            if (!social&&splitFiles==null&&(outputs==null||outputs.length!=1)) throw new IOException("The media file could not be finalized.");
            File file=social?socialFile:splitFiles!=null?null:outputs[0];
            stats.transferred(splitFiles!=null?splitFiles[0].length()+splitFiles[1].length():file.length(),SystemClock.elapsedRealtime());
            // Release the network stage before waiting for bounded post-processing capacity.
            enterStage(id,title,operation,Pipeline.Stage.FINISH,"Waiting for final processing");
            if(splitFiles!=null){
                update(id,title,"Merging video and audio · FFmpeg",-1,true);
                file=Engine.mergeExactStreams(this,operation,splitFiles[0],splitFiles[1],new File(folder,"media."+expectedExt));
                for(File stream:splitFiles)Engine.remove(stream.getParentFile());
            }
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
            if(file.length()==0)throw new IOException("Empty media file. Refresh formats and retry.");
            if(split)Engine.verifyMerge(this,operation,file);
            if(file.getUsableSpace()<file.length())throw new IOException("Free up storage before saving this media.");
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
            Transfers.summary(this,id,Video.obj("speed",stats.average(),"downloaded",DownloadStats.size(file.length()),"eta",stats.elapsed(SystemClock.elapsedRealtime()),"engine",stats.engineSummary(),"transferSeconds",stats.transferSeconds(),"transferBytes",stats.transferBytes()));
            Transfers.assets(this,id,report);
            if(music&&o.optString("manualSource").isEmpty())Music.rememberDownloaded(this,track,source);
            Transfers.state(this,id,"done",warning.trim());
            try{completion(id,title,image?"Image":audio?"Audio":"Video");}catch(RuntimeException ignored){/* Notification failure cannot invalidate a saved download. */}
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
            connections.release(id);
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
    @Override public void onDestroy(){
        stopTasks();main.removeCallbacks(reevaluate);
        DownloadReadyJob.foreground(false);
        if(connectivity!=null)try{connectivity.unregisterNetworkCallback(networkChanges);}catch(RuntimeException ignored){}
        worker.shutdownNow();metadata.shutdownNow();super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
