package app.linkdrop;
import org.json.*;
public final class MediaFormatPolicyTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static JSONObject format(String id,String ext,String v,String a,long size)throws Exception{
        return new JSONObject().put("format_id",id).put("ext",ext).put("vcodec",v).put("acodec",a)
            .put("filesize",size).put("url","https://rr1.example.googlevideo.com/videoplayback?x=y").put("protocol","https");
    }
    static String raw(JSONObject v,JSONObject a){return new JSONObject().put("formats",new JSONArray().put(v).put(a)).toString();}
    public static void main(String[] args)throws Exception{
        JSONObject v=format("315","webm","vp9","none",5*TurboPolicy.GIB),a=format("251","webm","none","opus",5*TurboPolicy.MIB);
        JSONObject[] pair=MediaFormatPolicy.splitMediaFormats(raw(v,a),"315+251","webm");
        check(pair!=null&&pair[0].getString("selector").equals("315")&&pair[1].getLong("media_size")==5*TurboPolicy.MIB,"exact pair and small audio");
        check(MediaFormatPolicy.splitMediaFormats(raw(v,a),"315+251","mp4")==null,"incompatible output");
        check(MediaFormatPolicy.splitMediaFormats(raw(v,a),"315+315","webm")==null,"duplicate ID");
        check(MediaFormatPolicy.splitMediaFormats(raw(v,a),"251+315","webm")==null,"wrong order");
        check(MediaFormatPolicy.splitMediaFormats(raw(v,a),"bestvideo+bestaudio","webm")==null,"nonexact selector");
        check(MediaFormatPolicy.ariaMediaFormat(raw(v,a),"251","webm")!=null,"no 32 MiB threshold");
        a.put("protocol","m3u8_native");check(MediaFormatPolicy.splitMediaFormats(raw(v,a),"315+251","webm")!=null,"native audio independent of aria eligibility");a.put("protocol","https");
        a.put("filesize",0);check(MediaFormatPolicy.splitMediaFormats(raw(v,a),"315+251","webm")!=null,"unknown audio size retained");a.put("filesize",5*TurboPolicy.MIB);
        v.put("filesize",0);check(MediaFormatPolicy.splitMediaFormats(raw(v,a),"315+251","webm")!=null,"probe unknown split video size");check(MediaFormatPolicy.ariaMediaFormat(raw(v,a),"315","webm",true)!=null,"probe unknown size for single video");v.put("filesize",5*TurboPolicy.GIB);
        v.put("has_drm",true);check(MediaFormatPolicy.splitMediaFormats(raw(v,a),"315+251","webm")==null,"DRM");v.remove("has_drm");
        v.put("http_headers",new JSONObject().put("Cookie","secret"));check(MediaFormatPolicy.splitMediaFormats(raw(v,a),"315+251","webm")==null,"unapproved header");v.remove("http_headers");
        v.put("protocol","m3u8_native");check(MediaFormatPolicy.splitMediaFormats(raw(v,a),"315+251","webm")==null,"fragmented");v.put("protocol","https");
        v.put("url","https://googlevideo.com.evil.example/v");check(MediaFormatPolicy.splitMediaFormats(raw(v,a),"315+251","webm")==null,"origin validation");
        System.out.println("Exact media format routing fixtures passed");
    }
}
