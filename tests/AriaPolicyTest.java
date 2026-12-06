package app.linkdrop;
public class AriaPolicyTest{
 public static void main(String[] args){
  if(!AriaPolicy.safeUrl("https://rr1.googlevideo.com/videoplayback?x=1")||AriaPolicy.safeUrl("http://rr1.googlevideo.com/x")||AriaPolicy.safeUrl("https://rr1.googlevideo.com.evil.test/x")||AriaPolicy.safeUrl("https://user@rr1.googlevideo.com/x"))throw new AssertionError("URL policy");
  if(!AriaPolicy.safeHeader("User-Agent","Test")||AriaPolicy.safeHeader("Cookie","secret")||AriaPolicy.safeHeader("Referer","bad\r\nvalue"))throw new AssertionError("header policy");
  System.out.println("aria2 safety policy passed");
 }
}
