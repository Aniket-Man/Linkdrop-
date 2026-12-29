package app.linkdrop;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

public final class DownloadReadyJob extends JobService {
    private static final int WIFI=70, ANY=71, USER_WIFI=73;
    public static final class Recovery extends android.content.BroadcastReceiver {
        @Override public void onReceive(Context context,Intent intent){
            PendingResult result=goAsync();
            new Thread(()->{
                try{Transfers.init(context);schedule(context);}
                finally{result.finish();}
            },"LinkDrop recovery").start();
        }
    }
    static synchronized boolean immediateWifi(Context ctx){
        if(Build.VERSION.SDK_INT<34||foreground||!running.isEmpty())return false;
        try{
            JobScheduler scheduler=ctx.getSystemService(JobScheduler.class);
            if(scheduler==null||wifi(ctx)==null||scheduler.getPendingJob(USER_WIFI)!=null)return false;
            JobInfo job=new JobInfo.Builder(USER_WIFI,new ComponentName(ctx,DownloadReadyJob.class))
                .setRequiredNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build())
                .setUserInitiated(true).build();
            return scheduler.schedule(job)==JobScheduler.RESULT_SUCCESS;
        }catch(RuntimeException unavailable){return false;}
    }

    private void showProgress(Run run,String id,String title,String text,int pct){
        if(Build.VERSION.SDK_INT<34||run.parameters.getJobId()!=USER_WIFI||run.stopped)return;
        NotificationManager manager=getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("file-progress","File transfers",NotificationManager.IMPORTANCE_LOW));
        Notification.Builder b=new Notification.Builder(this,"file-progress").setSmallIcon(R.drawable.notify)
            .setContentTitle(title).setContentText(text).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this,73,new Intent(this,MainActivity.class).setAction("app.linkdrop.DOWNLOADS"),PendingIntent.FLAG_IMMUTABLE))
            .setProgress(100,Math.max(0,pct),pct<0);
        if(id!=null)b.addAction(TransferService.control(this,id,"pause"));
        setNotification(run.parameters,USER_WIFI,b.build(),JOB_END_NOTIFICATION_POLICY_REMOVE);
    }
    private static final String CHANNEL="scheduled-files";

    private static final Map<Integer,Run> running=new HashMap<>();
    private static final Map<String,Engine.Task> transfers=new HashMap<>();
    private static boolean foreground;

    private static final class Run {
        final JobParameters parameters;
        volatile boolean stopped;
        Engine.Task task;
        long lastNotice;
        Run(JobParameters parameters){this.parameters=parameters;}
    }

    static synchronized void foreground(boolean active){foreground=active;}
    static synchronized boolean hasWorkers(){return !transfers.isEmpty();}
    static synchronized boolean stopTransfer(Context ctx,String id,boolean pause){
        Engine.Task task=transfers.get(id);
        if(task==null)return false;
        synchronized(Transfers.class){
            JSONObject job=Transfers.get(id);
            if(job!=null&&"active".equals(job.optString("state"))){
                Transfers.state(ctx,id,pause?"pausing":"canceling",pause?"Pausing download…":"Canceling download…");
                task.cancel();
            }
        }
        return true;
    }

    static Network wifi(Context ctx){
        ConnectivityManager manager=ctx.getSystemService(ConnectivityManager.class);
        Network network=manager==null?null:manager.getActiveNetwork();
        NetworkCapabilities caps=network==null?null:manager.getNetworkCapabilities(network);
        return caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            &&caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)?network:null;
    }

    static synchronized void schedule(Context ctx){
        JobScheduler scheduler=ctx.getSystemService(JobScheduler.class);
        if(scheduler==null)return;
        for(boolean wifi:new boolean[]{false,true}){
            int id=wifi?WIFI:ANY;
            if(running.containsKey(id))continue;
            long time=Transfers.directWakeTime(wifi);
            if(time==Long.MAX_VALUE){scheduler.cancel(id);continue;}
            JobInfo.Builder job=new JobInfo.Builder(id,new ComponentName(ctx,DownloadReadyJob.class))
                .setMinimumLatency(Math.max(0,time-System.currentTimeMillis())).setPersisted(true);
            if(wifi)job.setRequiredNetwork(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build());
            else job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
            try{scheduler.schedule(job.build());}catch(RuntimeException ignored){}
        }
    }

    @Override public boolean onStartJob(JobParameters parameters){
        Transfers.init(this);
        Run run=new Run(parameters);
        synchronized(DownloadReadyJob.class){
            if(foreground||running.containsKey(parameters.getJobId()))return false;
            running.put(parameters.getJobId(),run);
        }
        showProgress(run,null,"LinkDrop","Preparing Wi-Fi transfer",-1);
        new Thread(()->work(run),"LinkDrop scheduled download").start();
        return true;
    }

    private void work(Run run){
        boolean requiresWifi=run.parameters.getJobId()!=ANY;
        boolean retry=false,rate=false;
        try{
            while(!run.stopped){
                Network network=requiresWifi?wifi(this):null;
                if(requiresWifi&&network==null){retry=true;break;}
                JSONObject job;
                Engine.Task task=new Engine.Task();
                synchronized(DownloadReadyJob.class){
                    if(foreground||run.stopped)break;
                    job=Transfers.claimScheduled(this,requiresWifi);
                    if(job==null)break;
                    run.task=task;transfers.put(job.optString("id"),task);
                }
                task.bindRunner();
                try{rate=download(run,job,task,network==null?0:network.getNetworkHandle());}
                finally{
                    task.unbindRunner();
                    Thread.interrupted();
                    synchronized(DownloadReadyJob.class){run.task=null;transfers.remove(job.optString("id"));}
                }
                if(rate)break;
            }
        }finally{
            boolean rateLimited=rate;
            boolean retryLater=retry&&!rate;
            new Handler(Looper.getMainLooper()).post(()->{
                synchronized(DownloadReadyJob.class){running.remove(run.parameters.getJobId(),run);}
                if(!run.stopped)jobFinished(run.parameters,retryLater);
                if(!run.stopped&&!retryLater&&!rateLimited)schedule(this);
            });
        }
    }

    private boolean download(Run run,JSONObject job,Engine.Task task,long network){
        String id=job.optString("id");
        File folder=DirectDownload.directory(this,id);
        DownloadStats stats=new DownloadStats(SystemClock.elapsedRealtime());
        boolean preserve=false;
        try{
            if(!folder.mkdirs()&&!folder.isDirectory())throw new IOException("Could not create the download folder.");
            JSONObject options=job.getJSONObject("option");
            showProgress(run,id,job.optString("title"),"Downloading over Wi-Fi",-1);
            int budget=1;
            if(run.parameters.getJobId()==USER_WIFI && options.optInt("limitKib")==0 &&
                    getSharedPreferences("settings",0).getInt("parallel",5)>1){
                android.os.PowerManager power=getSystemService(android.os.PowerManager.class);
                NetworkCapabilities caps=getSystemService(ConnectivityManager.class).getNetworkCapabilities(run.parameters.getNetwork());
                if(caps!=null&&power!=null)budget=TurboPolicy.connectionCap(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                    caps.getLinkDownstreamBandwidthKbps(),power.isPowerSaveMode(),getSystemService(android.app.ActivityManager.class).isLowRamDevice(),power.getCurrentThermalStatus());
            }
            JSONObject result=Engine.downloadDirect(this,task,job.getString("url"),folder,options.optString("sha256"),
                options.optInt("limitKib")*1024,budget,network,(bytes,total,engine)->{
                    stats.restore(bytes);stats.sample("scheduled",bytes,total,0,-1,SystemClock.elapsedRealtime());
                    long now=SystemClock.elapsedRealtime();
                    if(now-run.lastNotice>=1000){
                        run.lastNotice=now;
                        showProgress(run,id,job.optString("title"),stats.downloaded()+" · "+stats.speed()+" · "+stats.eta(),
                            total>0?(int)Math.min(100,bytes*100.0/total):-1);
                    }
                    Transfers.progress(id,total>0?(int)Math.min(100,bytes*100.0/total):-1,
                        "Downloading file · "+engine,stats.speed(),stats.downloaded(),stats.eta());
                });
            File file=new File(folder,"data.part");
            stats.transferred(file.length(),SystemClock.elapsedRealtime());
            Transfers.progress(id,-1,"Saving to Downloads",stats.speed(),stats.downloaded(),"Processing");
            showProgress(run,null,job.optString("title"),"Saving to Downloads",-1);
            String filename=DirectDownload.save(this,job,task,file,result,stats);
            try{complete(id,filename);}catch(RuntimeException ignored){}
            return false;
        }catch(Exception error){
            String reason=error instanceof IOException&&error.getMessage()!=null?error.getMessage():"Scheduled file download interrupted.";
            synchronized(Transfers.class){
                String state=job.optString("state");
                if("pausing".equals(state)){
                    preserve=true;Transfers.state(this,id,"paused","Download paused.");TransferService.paused(this,id);
                }else if("canceling".equals(state)){
                    Transfers.state(this,id,"canceled","Download canceled.");
                }else if("active".equals(state)){
                    preserve=run.stopped||reason.contains("(LD-NETWORK)");
                    Transfers.state(this,id,run.stopped?"queued":"failed",reason);
                }
            }
            return reason.contains("(LD-RATE)");
        }finally{
            Thread.interrupted();
            if(!preserve||!DirectDownload.hasPartial(folder))Engine.remove(folder);
        }
    }

    private void complete(String id,String filename){
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            return;
        Intent open=new Intent(this,MainActivity.class).setAction("app.linkdrop.DOWNLOADS").putExtra("jobId",id);
        PendingIntent action=PendingIntent.getActivity(this,id.hashCode(),open,
            PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        NotificationManager notifications=getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL,"Scheduled downloads",NotificationManager.IMPORTANCE_DEFAULT));
        notifications.notify(id,72,new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.notify)
            .setContentTitle("Download complete").setContentText(filename).setContentIntent(action).setAutoCancel(true).build());
    }

    @Override public boolean onStopJob(JobParameters parameters){
        synchronized(DownloadReadyJob.class){
            Run run=running.get(parameters.getJobId());
            if(run!=null){
                run.stopped=true;
                if(run.task!=null)run.task.cancel();
            }
        }
        return true;
    }
}
