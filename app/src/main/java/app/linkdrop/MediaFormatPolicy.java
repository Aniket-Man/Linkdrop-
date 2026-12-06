package app.linkdrop;
import org.json.*;
import java.util.*;
/** Pure selected-format validation; no network or Android runtime dependency. */
final class MediaFormatPolicy {
    static JSONObject ariaMediaFormat(String raw,String selector,String ext){return ariaMediaFormat(raw,selector,ext,false);}
    static JSONObject ariaMediaFormat(String raw,String selector,String ext,boolean allowUnknownSize){
        if(raw==null||!selector.matches("[0-9]{1,6}")||!ext.matches("[A-Za-z0-9]{1,8}"))return null;
        try{
            JSONObject info=new JSONObject(raw);
            if(info.optBoolean("has_drm")||info.optBoolean("is_live"))return null;
            JSONArray formats=info.optJSONArray("formats");
            if(formats==null)return null;
            for(int i=0;i<formats.length();i++){
                JSONObject format=formats.optJSONObject(i);
                if(format==null||!selector.equals(format.optString("format_id")))continue;
                java.net.URI url=DirectFilePolicy.parse(format.optString("url"));
                if(url==null||!"https".equalsIgnoreCase(url.getScheme())||
                    !url.getHost().toLowerCase(Locale.ROOT).endsWith(".googlevideo.com")||
                    !ext.equals(format.optString("ext"))||!"https".equals(format.optString("protocol"))||
                    format.optBoolean("has_drm")||format.has("fragments")||
                    (!allowUnknownSize&&format.optLong("filesize")<=0))return null;
                JSONObject headers=format.optJSONObject("http_headers");
                if(headers==null)headers=info.optJSONObject("http_headers");
                JSONObject safe=new JSONObject();
                if(headers!=null)for(Iterator<String> names=headers.keys();names.hasNext();){
                    String name=names.next(),value=headers.optString(name);
                    if(!Arrays.asList("user-agent","accept","accept-language","sec-fetch-mode").contains(name.toLowerCase(Locale.ROOT))||
                        value.length()>2048||value.chars().anyMatch(ch->ch<32||ch>126))return null;
                    String canonical=Arrays.asList("User-Agent","Accept","Accept-Language","Sec-Fetch-Mode").stream()
                        .filter(key->key.equalsIgnoreCase(name)).findFirst().get();
                    safe.put(canonical,value);
                }
                return new JSONObject().put("url",url.toASCIIString()).put("media_size",Math.max(0,format.optLong("filesize"))).put("headers",safe).put("ext",ext);
            }
        }catch(Exception ignored){}
        return null;
    }

    /** Only the exact selected video and audio representations may be transferred in parallel.
     * Unknown exact sizes are verified by the range probe or native download; incompatible formats remain native. */
    static JSONObject[] splitMediaFormats(String raw,String selector,String outputExt){
        if(raw==null||!selector.matches("[0-9]{1,6}\\+[0-9]{1,6}")||!Arrays.asList("mp4","webm","mkv").contains(outputExt))return null;
        try{
            String[] ids=selector.split("\\+");if(ids[0].equals(ids[1]))return null;
            JSONArray formats=new JSONObject(raw).getJSONArray("formats");
            JSONObject v=null,a=null;
            for(int i=0;i<formats.length();i++){JSONObject x=formats.optJSONObject(i);if(x==null)continue;
                if(ids[0].equals(x.optString("format_id")))v=x;
                if(ids[1].equals(x.optString("format_id")))a=x;
            }
            if(v==null||a==null||!codec(v,"vcodec")||codec(v,"acodec")||codec(a,"vcodec")||!codec(a,"acodec"))return null;
            String ve=v.optString("ext"),ae=a.optString("ext");
            if(!Arrays.asList("mp4","webm").contains(ve)||!Arrays.asList("m4a","webm").contains(ae))return null;
            if(!"mkv".equals(outputExt)&&!("mp4".equals(outputExt)&&"mp4".equals(ve)&&"m4a".equals(ae))&&!("webm".equals(outputExt)&&"webm".equals(ve)&&"webm".equals(ae)))return null;
            // Native audio need not satisfy aria2 direct HTTP eligibility.
            if(v.optBoolean("has_drm")||a.optBoolean("has_drm"))return null;
            JSONObject info=new JSONObject(raw);if(info.optBoolean("has_drm")||info.optBoolean("is_live"))return null;
            JSONObject video=ariaMediaFormat(raw,ids[0],ve,true);
            if(video==null)return null;
            JSONObject audio=new JSONObject().put("selector",ids[1]).put("ext",ae).put("media_size",Math.max(0,a.optLong("filesize")));
            video.put("selector",ids[0]);video.put("video_transport",true);return new JSONObject[]{video,audio};
        }catch(Exception e){return null;}
    }
    static String rejection(String raw,String selector,String ext){
        if(raw==null)return "format metadata unavailable";
        if(ariaMediaFormat(raw,selector,ext,true)!=null)return "";
        if(!selector.matches("[0-9]{1,6}"))return "non-exact format";
        try{
            JSONObject info=new JSONObject(raw);if(info.optBoolean("has_drm")||info.optBoolean("is_live"))return "protected or live format";
            JSONArray formats=info.optJSONArray("formats");if(formats==null)return "no format list";
            for(int i=0;i<formats.length();i++){JSONObject x=formats.optJSONObject(i);if(x==null||!selector.equals(x.optString("format_id")))continue;
                if(x.has("fragments")||!"https".equals(x.optString("protocol")))return "fragmented or unsupported protocol";
                return "unsupported origin, container or headers";
            }
        }catch(Exception ignored){}
        return "selected format unavailable";
    }
    private static boolean codec(JSONObject f,String key){String c=f.optString(key,"");return !c.isEmpty()&&!"none".equals(c)&&!"null".equals(c);}
    private MediaFormatPolicy(){}
}
