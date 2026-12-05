package app.linkdrop;
public class DownloadStatsTest {
 public static void main(String[] args){
  DownloadStats s=new DownloadStats(0);s.sample("video",1000000,2000000,1000000,1,1000);
  if(!s.downloaded().contains("1.00 MB / 2.00 MB")||!s.eta().equals("1 sec"))throw new AssertionError(s.downloaded());
  s.sample("video",2000000,2000000,1000000,0,2000);s.sample("audio",1000000,2000000,1000000,1,3000);
  if(!s.downloaded().startsWith("3.00 MB"))throw new AssertionError(s.downloaded());
  s.transferred(4000000,4000);
  if(s.average().isEmpty()||s.elapsed(5000).equals(""))throw new AssertionError();
 }
}
