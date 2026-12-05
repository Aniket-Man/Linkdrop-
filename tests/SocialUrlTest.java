package app.linkdrop;
public final class SocialUrlTest{
  public static void main(String[] a){
    eq("https://www.instagram.com/reel/ABCde123/","Look https://www.instagram.com/reel/ABCde123/?igsh=123");
    eq("https://x.com/i/web/status/123456789","https://twitter.com/example/status/123456789/photo/1?s=20");
    eq("https://x.com/i/web/status/123","https://x.com/i/web/status/123");
    eq(null,"https://instagram.com.evil.test/p/ABCDE/");
    eq(null,"https://x.com@evil.example/user/status/123");
    eq(null,"https://www.instagram.com/example/");
    if(!SocialUrl.cdn("https://pbs.twimg.com/media/example?format=jpg")||SocialUrl.cdn("https://pbs.twimg.com.evil.test/a")||SocialUrl.cdn("http://video.twimg.com/a"))throw new AssertionError("CDN validation");
    System.out.println("Social URL tests passed");
  }
  static void eq(String expected,String input){if(!java.util.Objects.equals(expected,SocialUrl.normalize(input)))throw new AssertionError(input);}
}
