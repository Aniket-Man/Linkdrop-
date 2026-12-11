package app.linkdrop;

/** Engine-independent policy. No network I/O, no implicit retries and no live transfer restarts.
 * The caller owns a shared budget and applies revised limits only to subsequent safe admissions.
 */
final class TurboPolicy {
    static final int MAX_JOBS=5,MAX_CONNECTIONS=8;
    static final long MIB=1024L*1024, GIB=1024*MIB;
    static int jobLimit(int preferred,int kbps,boolean saver,boolean lowRam,int thermal){
        if(saver||lowRam||thermal>=2)return 1;
        int n=Math.max(1,Math.min(MAX_JOBS,preferred));
        if(kbps>0&&kbps<1500)return Math.min(n,2);
        if(kbps>0&&kbps<5000)return Math.min(n,3);
        return n;
    }
    static int connectionCap(boolean unmetered,int kbps,boolean saver,boolean lowRam,int thermal){
        if(saver||lowRam||thermal>=2)return 1;
        if(kbps>0&&kbps<5000)return 2;
        if(!unmetered)return kbps>=50000?4:2;
        if(kbps>=50000)return MAX_CONNECTIONS;
        return 4;
    }
    static int fileCap(long bytes,boolean rangeSupported){
        if(!rangeSupported||bytes<10*MIB)return 1;
        if(bytes<50*MIB)return 2;
        if(bytes<250*MIB)return 4;
        if(bytes<GIB)return 6;
        return MAX_CONNECTIONS;
    }
    static int initialConnections(long bytes,boolean rangeSupported,int budget,int activeJobs){
        int cap=Math.min(fileCap(bytes,rangeSupported),Math.max(0,budget));
        int preferred=bytes<50*MIB?2:4;
        return Math.min(cap,Math.max(1,preferred/Math.max(1,activeJobs)));
    }
    /** One complete observation window after each trial, followed by a stable hold window.
     * Rates must represent comparable aggregate throughput, not a single connection's speed.
     */
    static final class Controller {
        private int target=1,baselineTarget=1,hold=0;
        private long baseline=0;
        private boolean trial;
        synchronized int target(){return target;}
        synchronized int observe(long bytesPerSecond,int cap,boolean comparable,boolean congestion,boolean providerBlocked){
            cap=Math.max(1,Math.min(MAX_CONNECTIONS,cap));
            if(providerBlocked){target=0;baseline=0;trial=false;hold=2;return 0;}
            if(target==0)return 0; // explicit user retry starts a new controller
            if(target>cap||congestion){target=Math.max(1,Math.min(cap,Math.max(1,target/2)));trial=false;baseline=0;hold=2;return target;}
            if(!comparable||bytesPerSecond<=0){trial=false;baseline=0;hold=1;return target;}
            if(trial){
                if(bytesPerSecond<baseline*1.05){target=Math.min(cap,baselineTarget);hold=2;}
                else hold=1;
                trial=false;baseline=0;return target;
            }
            if(hold>0){hold--;return target;}
            if(target<cap){baseline=bytesPerSecond;baselineTarget=target;target++;trial=true;}
            return target;
        }
    }
    private TurboPolicy(){}
}
