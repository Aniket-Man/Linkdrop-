package app.linkdrop;
public class DownloadStatsTest {
 public static void main(String[] args){
  DownloadStats s=new DownloadStats(0);s.sample("video",1000000,2000000,1000000,1,1000);
  if(!s.downloaded().contains("1.00 MB / 2.00 MB")||!s.eta().equals("1 sec"))throw new AssertionError(s.downloaded());
  s.sample("video",2000000,2000000,1000000,0,2000);s.sample("audio",1000000,2000000,1000000,1,3000);
  if(!s.downloaded().startsWith("3.00 MB"))throw new AssertionError(s.downloaded());
  s.transferred(4000000,4000);
  if(s.average().isEmpty()||s.elapsed(5000).equals(""))throw new AssertionError();
  s.engine("video","aria2 · 2 active / 4 max");s.engine("audio","yt-dlp");
  if(!s.engineSummary().equals("Video: Adaptive aria2 · Audio: yt-dlp")||s.transferSeconds()!=2||s.transferBytes()!=3000000)throw new AssertionError("Transfer benchmark summary");
  s.engine("video","Cronet · HTTP/3");if(!s.engineSummary().contains("HTTP/3"))throw new AssertionError("Negotiated transport");
  DownloadStats smooth=new DownloadStats(0);smooth.sample("combined",0,10000000,0,-1,0);smooth.sample("combined",2000000,10000000,0,-1,1000);smooth.sample("combined",3000000,10000000,0,-1,2000);
  if(!smooth.speed().equals("1.65 MB/s"))throw new AssertionError("Smoothed speed "+smooth.speed());
  smooth.restartProgress();smooth.sample("combined",100,1000,0,-1,3000);if(!smooth.downloaded().equals("100 B / 1.0 KB"))throw new AssertionError("Fallback progress reset");
  DownloadStats resumed=new DownloadStats(0);
  resumed.restore(3000000);resumed.sample("direct",3000000,6000000,0,-1,1000);
  resumed.sample("direct",4000000,6000000,0,-1,2000);
  if(!resumed.speed().equals("1.00 MB/s")||!resumed.average().equals("1.00 MB/s")||
      !resumed.downloaded().equals("4.00 MB / 6.00 MB"))throw new AssertionError("Restored bytes must not inflate throughput");
 }
}
