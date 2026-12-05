package app.linkdrop;
import android.app.job.*;
import org.json.JSONObject;
public class UpdateCheckJob extends JobService {
    private Thread worker;
    @Override public boolean onStartJob(JobParameters p){
        if(!UpdateManager.prefs(this).getBoolean("autoUpdate",true))return false;
        worker=new Thread(()->{try{JSONObject result=UpdateManager.check(this);if(!Thread.currentThread().isInterrupted()){UpdateManager.cacheOffer(this,result);if(result!=null)UpdateManager.notifyAvailable(this,result);}}catch(Exception ignored){}finally{if(!Thread.currentThread().isInterrupted())jobFinished(p,false);}},"Linkdrop-update-check");worker.start();return true;
    }
    @Override public boolean onStopJob(JobParameters p){if(worker!=null)worker.interrupt();return false;}
}
