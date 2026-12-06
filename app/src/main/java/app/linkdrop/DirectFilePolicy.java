package app.linkdrop;
import java.net.URI;
import java.util.Locale;

/** Pure URL and representation validation shared by future universal-transfer engines.
 * DNS resolution, redirect validation and TLS enforcement belong to the transport layer. */
final class DirectFilePolicy {
    static URI parse(String raw){
        if(raw==null||raw.length()>8192||raw.isEmpty()||!raw.equals(raw.trim()))return null;
        try{
            URI u=URI.create(raw);String scheme=u.getScheme(),host=u.getHost();
            if(scheme==null||host==null||!(scheme.equalsIgnoreCase("https")||scheme.equalsIgnoreCase("http"))||
                u.getRawUserInfo()!=null||u.getRawFragment()!=null||host.endsWith(".")||host.indexOf(':')>=0||
                u.getPort()!=-1&&u.getPort()!=(scheme.equalsIgnoreCase("https")?443:80))return null;
            String h=host.toLowerCase(Locale.ROOT);
            if(h.equals("localhost")||h.endsWith(".localhost")||h.endsWith(".local")||h.endsWith(".internal")||
                h.matches("[0-9.]+")||!h.contains("."))return null;
            return u;
        }catch(IllegalArgumentException e){return null;}
    }
    static String filename(String name){
        if(name==null)name="";
        String clean=name.replaceAll("[\\p{Cntrl}\\p{Cf}\\\\/:*?\"<>|]","_").trim();
        while(clean.startsWith("."))clean=clean.substring(1);
        while(clean.endsWith(".")||clean.endsWith(" "))clean=clean.substring(0,clean.length()-1);
        if(clean.isEmpty())clean="download";
        if(clean.codePointCount(0,clean.length())>120)clean=clean.substring(0,clean.offsetByCodePoints(0,120));
        return clean;
    }
    static boolean rangeResponse(long start,long end,long total,String contentRange,int status){
        if(status!=206||start<0||end<start||total<=end||contentRange==null)return false;
        return contentRange.trim().equals("bytes "+start+"-"+end+"/"+total);
    }
    static boolean canResume(String oldEtag,String newEtag,long oldSize,long newSize){
        return oldSize>0&&oldSize==newSize&&oldEtag!=null&&oldEtag.length()>2&&oldEtag.startsWith("\"")&&oldEtag.endsWith("\"")&&oldEtag.equals(newEtag);
    }
    private DirectFilePolicy(){}
}
