package app.linkdrop;
final class StreamBudget {
    static int share(int cap,int active){return Math.max(1,cap/Math.max(1,active));}
    static int video(int granted,long bytes){if(granted<2)return 0;return Math.min(granted-1,bytes>0?TurboPolicy.fileCap(bytes,true):TurboPolicy.MAX_CONNECTIONS);}
    private StreamBudget(){}
}
