package app.linkdrop;
/** Per-response decision only. No shared deadline or automatic waiting period. */
final class RequestGate {
    static boolean requiresUserRetry(String message){
        return message!=null&&message.contains("(LD-RATE)");
    }
    private RequestGate(){}
}
