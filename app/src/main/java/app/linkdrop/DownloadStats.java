package app.linkdrop;
import java.util.Locale;
final class DownloadStats {
    private long start, transferStart=-1, transferEnd=-1, bytes, previousBytes, partBytes, total;
    private long restored, windowAt=-1,windowBytes;
    private String part="";
    private String videoEngine="",audioEngine="";
    private double speed;
    private long eta=-1;
    DownloadStats(long start){this.start=start;}
    static long number(String s){try{double d=Double.parseDouble(s);return Double.isFinite(d)&&d>=0&&d<Long.MAX_VALUE?(long)d:-1;}catch(Exception e){return -1;}}
    synchronized void engine(String role,String label){
        String name=label.startsWith("aria2 TLS")?"aria2 TLS":label.startsWith("aria2")?"Adaptive aria2":
            label.startsWith("Cronet")?label:label.startsWith("yt-dlp")?"yt-dlp":"";
        if("video".equals(role))videoEngine=name;else if("audio".equals(role))audioEngine=name;
    }
    synchronized String engineSummary(){
        if(videoEngine.isEmpty())return audioEngine;
        return audioEngine.isEmpty()?videoEngine:"Video: "+videoEngine+" · Audio: "+audioEngine;
    }
    synchronized long transferSeconds(){return transferStart>=0&&transferEnd>=transferStart?(transferEnd-transferStart)/1000:-1;}
    synchronized long transferBytes(){return Math.max(0,bytes-restored);}
    synchronized void restore(long count){if(transferStart<0)restored=Math.max(0,count);}
    synchronized void sample(String stream,long count,long expected,double rate,long seconds,long now){
        if(transferStart<0)transferStart=now;
        if(!stream.equals(part)){previousBytes+=partBytes;partBytes=0;part=stream;}
        if(count>=0)partBytes=Math.max(partBytes,count);
        bytes=previousBytes+partBytes;total=expected>=partBytes&&expected>0?previousBytes+expected:0;
        if(windowAt<0){windowAt=now;windowBytes=bytes;if(rate>0&&Double.isFinite(rate))speed=rate;}
        else if(now-windowAt>=1000){
            double measured=Math.max(0,bytes-windowBytes)*1000.0/(now-windowAt);
            speed=speed<=0?measured:.35*measured+.65*speed;
            if(speed<1)speed=0;
            windowAt=now;windowBytes=bytes;
        }
        eta=total>0&&bytes>=total?0:total>bytes&&speed>0?(long)Math.ceil((total-bytes)/speed):seconds>=0?seconds:-1;
        transferEnd=now;
    }
    synchronized void restartProgress(){transferStart=-1;transferEnd=-1;bytes=previousBytes=partBytes=total=restored=windowBytes=0;windowAt=-1;part="";speed=0;eta=-1;}
    synchronized void transferred(long actual,long now){
        if(bytes==0)bytes=actual;
        if(transferStart<0)transferStart=now;
        if(transferEnd<transferStart)transferEnd=now;
        total=bytes;eta=0;
    }
    static String size(long n){if(n<0)return "";if(n>=1000000000)return String.format(Locale.ROOT,"%.2f GB",n/1e9);if(n>=1000000)return String.format(Locale.ROOT,"%.2f MB",n/1e6);if(n>=1000)return String.format(Locale.ROOT,"%.1f KB",n/1e3);return n+" B";}
    static String time(long s){if(s<0)return "";return s>=3600?String.format(Locale.ROOT,"%dh %02dm",s/3600,s%3600/60):s>=60?String.format(Locale.ROOT,"%dm %02ds",s/60,s%60):s+" sec";}
    synchronized String downloaded(){return bytes>0?size(bytes)+(total>bytes?" / "+size(total):""):"";}
    synchronized String speed(){return speed>0?size((long)speed)+"/s":"";}
    synchronized String eta(){return time(eta);}
    synchronized String average(){return bytes>restored&&transferEnd>transferStart?size((long)((bytes-restored)*1000.0/(transferEnd-transferStart)))+"/s":"";}
    synchronized String elapsed(long now){return time(Math.max(0,(now-start)/1000));}
}
