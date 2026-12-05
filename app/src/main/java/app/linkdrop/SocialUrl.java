package app.linkdrop;
import java.net.URI;
import java.util.Locale;
import java.util.regex.*;
final class SocialUrl {
    private static final Pattern LINK=Pattern.compile("(?i)(?<![\\w.@/-])(?:https?://)?(?:www\\.|m\\.|mobile\\.)?(?:instagram\\.com|x\\.com|twitter\\.com)/[^\\s<>]+");
    static String normalize(String input){
        if(input==null||input.length()>16384)return null;
        Matcher m=LINK.matcher(input);
        while(m.find())try{
            String s=m.group().replaceAll("[.,!?)\\]\\u0022]+$","");
            if(!s.matches("(?i)^https?://.*"))s="https://"+s;
            URI u=URI.create(s);if(u.getUserInfo()!=null||u.getPort()!=-1||u.getHost()==null)continue;
            String h=u.getHost().toLowerCase(Locale.ROOT).replaceFirst("^(www|m|mobile)\\.","");
            String path=u.getRawPath();
            if("instagram.com".equals(h)&&path.matches("/(?:p|reel|reels|tv)/[A-Za-z0-9_-]{5,40}/?"))
                return "https://www.instagram.com/"+path.split("/")[1].replace("reels","reel")+"/"+path.split("/")[2]+"/";
            if(("x.com".equals(h)||"twitter.com".equals(h))&&path.matches("/(?:[A-Za-z0-9_]{1,30}/status|i/web/status)/[0-9]{1,25}(?:/(?:photo|video)/[1-9][0-9]*)?/?")){
                String[] parts=path.split("/");int index=parts[1].equals("i")&&parts[2].equals("web")?4:3;
                return "https://x.com/i/web/status/"+parts[index];
            }
        }catch(RuntimeException ignored){}
        return null;
    }
    static boolean supported(String url){return url!=null&&(url.startsWith("https://www.instagram.com/")||url.startsWith("https://x.com/i/web/status/"));}
    static String platform(String url){return url.startsWith("https://www.instagram.com/")?"instagram":"x";}
    static boolean cdn(String url){
        try{URI u=URI.create(url);String h=u.getHost();if(!"https".equalsIgnoreCase(u.getScheme())||h==null||u.getUserInfo()!=null||u.getPort()!=-1)return false;
            h=h.toLowerCase(Locale.ROOT);return h.equals("pbs.twimg.com")||h.equals("video.twimg.com")||h.endsWith(".cdninstagram.com")||h.endsWith(".fbcdn.net");
        }catch(RuntimeException e){return false;}
    }
    private SocialUrl(){}
}
