package app.linkdrop;

import android.content.Context;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** A serialized, idle-expiring lookup-only Python process. Transfers keep the proven CLI path. */
final class LookupWorker {
    static final class Rejected extends IOException { Rejected(String message){super(message);} }
    private static final ScheduledThreadPoolExecutor clock=new ScheduledThreadPoolExecutor(2,r->{Thread t=new Thread(r,"LinkDrop-lookup-timer");t.setDaemon(true);return t;});
    static {clock.setRemoveOnCancelPolicy(true);}
    private static Process process;
    private static BufferedReader input;
    private static BufferedWriter output;
    private static ScheduledFuture<?> idle;
    private static long epoch,sequence;
    private static void cancelIdle(){epoch++;if(idle!=null)idle.cancel(false);idle=null;}
    private static void close(){
        cancelIdle();
        if(process!=null)process.destroyForcibly();
        try{if(input!=null)input.close();}catch(IOException ignored){}
        try{if(output!=null)output.close();}catch(IOException ignored){}
        process=null;input=null;output=null;
    }
    private static void ensure(Context ctx,File home)throws IOException {
        if(process!=null&&process.isAlive())return;
        close();
        process=Engine.startLookupWorker(ctx,home);
        Process p=process;
        input=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8));
        output=new BufferedWriter(new OutputStreamWriter(p.getOutputStream(),StandardCharsets.UTF_8));
        Thread drain=new Thread(()->{try(InputStream in=p.getErrorStream()){byte[] b=new byte[4096];while(in.read(b)!=-1){}}catch(IOException ignored){}},"LinkDrop-lookup-stderr");
        drain.setDaemon(true);drain.start();
    }
    private static void expire(){
        cancelIdle();long token=epoch;
        idle=clock.schedule(()->{synchronized(LookupWorker.class){if(token==epoch)close();}},45,TimeUnit.SECONDS);
    }
    static synchronized void warm(Context ctx,File home)throws IOException {ensure(ctx,home);expire();}
    static synchronized String request(Context ctx,File home,Engine.Task task,List<String> args)throws Exception {
        task.check();try{Engine.checkCooldown();}catch(IOException e){throw new Rejected(e.getMessage());}ensure(ctx,home);cancelIdle();
        Process p=process;long id=++sequence;
        AtomicBoolean timedOut=new AtomicBoolean(false);
        ScheduledFuture<?> deadline=clock.schedule(()->{timedOut.set(true);p.destroyForcibly();},65,TimeUnit.SECONDS);
        boolean reuse=false;
        try {
            task.attach(p);
            JSONObject command=new JSONObject();
            command.put("id",id);command.put("args",new JSONArray(Engine.lookupArgs(ctx,home,args)));
            output.write(command.toString());output.newLine();output.flush();
            for(int i=0;i<32;i++){
                String line=input.readLine();
                if(line==null)throw new IOException("Lookup process exited");
                if(!line.startsWith("LDW1:"))continue;
                JSONObject response=new JSONObject(line.substring(5));
                if(response.optLong("id",-1)!=id)throw new IOException("Lookup response mismatch");
                task.check();
                if(response.optBoolean("internal",false))throw new IOException("Lookup protocol failed");
                if(response.optInt("code",-1)!=0)throw new Rejected(EngineFailure.describe(response.optString("error")));
                String result=response.getString("data");
                if(result.isEmpty())throw new IOException("Empty lookup response");
                // Verify JSON before releasing the worker; no signed URLs are logged.
                new JSONObject(result);
                reuse=true;
                return result;
            }
            throw new IOException("Missing lookup response");
        }catch(JSONException e){throw new IOException("Invalid lookup response",e);}
        catch(IOException e){
            task.check();
            if(timedOut.get())throw new Rejected("Video lookup timed out. Try again. (LD-NETWORK)");
            throw e;
        }finally{
            deadline.cancel(false);task.detach(p);
            if(reuse&&p.isAlive()&&!timedOut.get())expire();else close();
        }
    }
    private LookupWorker(){}
}
