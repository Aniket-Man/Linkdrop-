package app.linkdrop;
import java.net.URI;
import java.util.Locale;
import java.util.Arrays;
final class AriaPolicy {
    static boolean safeUrl(String raw){
        try{URI u=URI.create(raw);String host=u.getHost();
            return "https".equals(u.getScheme())&&u.getUserInfo()==null&&u.getPort()==-1&&host!=null&&host.toLowerCase(Locale.ROOT).endsWith(".googlevideo.com")&&raw.length()<16000;
        }catch(Exception ex){return false;}
    }
    static boolean safeHeader(String key,String value){
        return key!=null&&value!=null&&value.length()<3000&&!value.contains("\r")&&!value.contains("\n")&&
            Arrays.asList("user-agent","accept","accept-language","referer","origin","sec-fetch-mode").contains(key.toLowerCase(Locale.ROOT));
    }
    private AriaPolicy(){}
}
