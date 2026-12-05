package app.linkdrop;
import java.io.IOException;
/** Shared, monotonic cooldown policy; no retries of explicit service restrictions. */
final class RequestGate {
    static final int COOLDOWN_MS=120000;
    private long until;
    synchronized long remaining(long now){return Math.max(0,until-now);}
    synchronized void record(String message,long now){
        if(blocked(message))until=Math.max(until,now+COOLDOWN_MS);
    }
    static boolean blocked(String message){return message!=null&&(message.contains("(LD-RATE)")||message.contains("(LD-VERIFY)")||message.contains("(LD-HTTP)"));}
    synchronized void check(long now)throws IOException{
        long left=remaining(now);
        if(left>0)throw new IOException("YouTube requests are paused for "+((left+999)/1000)+" seconds to avoid repeated limits. Try later. (LD-COOLDOWN)");
    }
}
