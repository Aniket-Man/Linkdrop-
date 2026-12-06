package app.linkdrop;
import org.json.*;
import java.util.*;
/** Pure selected-format validation; no network or Android runtime dependency. */
final class MediaFormatPolicy {
    static JSONObject ariaMediaFormat(String raw,String selector,String ext){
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
                    format.optLong("filesize")<=0)return null;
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
                return new JSONObject().put("url",url.toASCIIString()).put("media_size",format.getLong("filesize")).put("headers",safe).put("ext",ext);
            }
        }catch(Exception ignored){}
        return null;
    }

    /** Only the exact selected video and audio representations may be transferred in parallel.
     * Return null for unsupported selectors, unknown sizes, or incompatible containers. */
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
            JSONObject video=ariaMediaFormat(raw,ids[0],ve),audio=ariaMediaFormat(raw,ids[1],ae);
            if(video==null||audio==null)return null;
            video.put("selector",ids[0]);audio.put("selector",ids[1]);return new JSONObject[]{video,audio};
        }catch(Exception e){return null;}
    }
    private static boolean codec(JSONObject f,String key){String c=f.optString(key,"");return !c.isEmpty()&&!"none".equals(c)&&!"null".equals(c);}
    private MediaFormatPolicy(){}
}
