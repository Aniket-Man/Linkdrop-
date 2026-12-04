package app.linkdrop;

/** Conservative per-job fragment limits, not a promise of bandwidth. */
final class FragmentPolicy {
    static int workers(boolean unmetered,int kbps,boolean batterySaver,boolean lowRam,int thermal,boolean cooldown) {
        if(cooldown||thermal>=3)return 1;
        if(batterySaver||lowRam||thermal>=2||!unmetered)return 2;
        if(kbps>=50000)return 6;
        if(kbps>=10000)return 4;
        return 3;
    }
    static boolean backOff(String message) {
        return message!=null&&(message.contains("(LD-VERIFY)")||message.contains("(LD-HTTP)")||message.contains("(LD-NETWORK)"));
    }
    static boolean refreshCached(String message) {
        return message!=null&&(message.contains("(LD-FORMAT)")||message.contains("(LD-HTTP)")||message.contains("(LD-ENGINE)"));
    }
    private FragmentPolicy(){}
}
