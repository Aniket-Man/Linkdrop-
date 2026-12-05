package app.linkdrop;
public final class RequestGateTest {
    public static void main(String[] args){
        if(!RequestGate.requiresUserRetry("YouTube rate limit (LD-RATE)"))throw new AssertionError("rate limits require manual retry");
        for(String code:new String[]{"(LD-HTTP)","(LD-VERIFY)","(LD-NETWORK)","(LD-AUTH)","(LD-FORMAT)",""})
            if(RequestGate.requiresUserRetry(code))throw new AssertionError("Individual errors must not stop the queue: "+code);
        if(RequestGate.requiresUserRetry(null))throw new AssertionError();
        System.out.println("No timer: only real rate-limit responses stop unstarted work");
    }
}
