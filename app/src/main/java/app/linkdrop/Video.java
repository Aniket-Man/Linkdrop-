package app.linkdrop;

import java.net.URI;
import java.util.*;
import java.util.regex.*;
import org.json.*;

final class Video {
    private static final Pattern LINK=Pattern.compile("(?i)(?<![\\w.@/-])(?:https?://)?(?:(?:www\\.|m\\.|music\\.)?youtube\\.com|(?:www\\.)?youtu\\.be)/[^\\s<>]+");
    static String url(String input) {
        if (input==null || input.length()>16384) return null;
        String music=Music.url(input);if(music!=null)return music;
        String social=SocialUrl.normalize(input);if(social!=null)return social;
        Matcher links=LINK.matcher(input);
        while (links.find()) {
            String text=links.group().replaceAll("[.,!?)\\]\\u0022]+$","");
            if (!text.matches("(?i)^https?://.*")) text="https://"+text;
            try {
                URI u=URI.create(text);
                if (u.getUserInfo()!=null || u.getPort()!=-1) continue;
                String[] path=u.getPath().split("/");
                String id=null;
                if (u.getHost().toLowerCase(Locale.ROOT).endsWith("youtu.be") && path.length==2) id=path[1];
                else if ("/watch".equals(u.getPath()) && u.getRawQuery()!=null)
                    for (String part:u.getRawQuery().split("&")) { if (part.startsWith("v=")) { id=part.substring(2); break; } }
                if (id==null && path.length==3 && Arrays.asList("shorts","live","embed","v").contains(path[1])) id=path[2];
                if (id!=null && id.matches("[a-zA-Z0-9_-]{11}")) return "https://www.youtube.com/watch?v="+id;
            } catch (RuntimeException ignored) { }
        }
        return null;
    }
    static JSONObject obj(Object... fields) throws JSONException {
        JSONObject json=new JSONObject();
        for (int i=0;i<fields.length;i+=2) json.put((String)fields[i],fields[i+1]);
        return json;
    }
    private static boolean present(JSONObject f,String key) {
        return !f.isNull(key) && !f.optString(key).isEmpty() && !f.optString(key).equals("none");
    }
    private static long bytes(JSONObject f) {
        long size=f.optLong("filesize",0);
        return size>0?size:f.optLong("filesize_approx",0);
    }
    private static String lang(JSONObject f) {
        String code=f.optString("language","");
        if (code.isEmpty()||code.equals("null")||code.equals("und")) return "";
        String name=Locale.forLanguageTag(code).getDisplayName(Locale.ENGLISH);
        return name.isEmpty()?code:name;
    }
    private static int rate(JSONObject f) {
        return (int)Math.round(f.optDouble("abr",f.optDouble("tbr",0)));
    }
    static JSONObject choices(JSONObject raw,String url) throws Exception {
        if (raw.optBoolean("is_live") || raw.optString("live_status").equals("is_upcoming"))
            throw new IllegalArgumentException("This stream is still live or scheduled. Try again after the replay is available.");
        JSONArray formats=raw.optJSONArray("formats");
        if (formats==null) throw new IllegalArgumentException("YouTube returned no downloadable formats.");
        List<JSONObject> videos=new ArrayList<>(), audio=new ArrayList<>();
        for (int i=formats.length()-1;i>=0;i--) {
            JSONObject f=formats.optJSONObject(i);
            if (f==null || f.optBoolean("has_drm") || !f.optString("format_id").matches("[a-zA-Z0-9_.-]+") || !present(f,"url")) continue;
            if (present(f,"vcodec") && f.optInt("height",0)>0) videos.add(f);
            else if (!present(f,"vcodec") && present(f,"acodec")) audio.add(f);
        }
        Map<String,JSONObject> uniqueV=new LinkedHashMap<>(),uniqueA=new LinkedHashMap<>();
        for (JSONObject f:videos) {
            int h=f.optInt("height"),w=f.optInt("width",h),quality=Math.min(w,h),fps=(int)Math.round(f.optDouble("fps",0));
            String ext=f.optString("ext"),id=f.optString("format_id"),hdr=f.optString("dynamic_range","");
            String dynamic=hdr.contains("HDR")||hdr.contains("HLG")||hdr.contains("DV")?hdr:"";
            String key=quality+"-"+fps+"-"+dynamic;
            if (uniqueV.containsKey(key)) continue;
            long size=bytes(f);
            String language=lang(f);
            if (!present(f,"acodec") && !audio.isEmpty()) {
                JSONObject a=audio.get(0);
                // Prefer audio in the default language, then pick a compatible container.
                for (JSONObject candidate:audio) {
                    if (!lang(candidate).equals(lang(a))) continue;
                    if ((ext.equals("mp4")&&candidate.optString("ext").equals("m4a")) ||
                        (ext.equals("webm")&&candidate.optString("ext").equals("webm"))) { a=candidate; break; }
                }
                id+="+"+a.getString("format_id");
                long other=bytes(a); size=size>0&&other>0?size+other:0;
                String ae=a.optString("ext");
                if (!(ext.equals("mp4")&&ae.equals("m4a")||ext.equals("webm")&&ae.equals("webm"))) ext="mkv";
                language=lang(a);
            } else if (!present(f,"acodec")) { language="Silent"; }
            String label=quality+"p"+(fps>30?" · "+fps+" fps":"")+(dynamic.isEmpty()?"":" · "+dynamic);
            uniqueV.put(key,obj("selector",id,"mode","video","label",label,"ext",ext,"bytes",size,"rank",quality,
                "fps",fps,"detail",ext.toUpperCase(Locale.ROOT)+(language.isEmpty()?"":" · "+language)));
        }
        for (JSONObject f:audio) {
            String ext=f.optString("ext"),codec=f.optString("acodec"),language=lang(f),id=f.optString("format_id");
            boolean drc=id.contains("drc")||f.optString("format_note","").toLowerCase(Locale.ROOT).contains("drc");
            String label=rate(f)>0?rate(f)+" kbps":"Original audio";
            String detail=ext.toUpperCase(Locale.ROOT)+" · "+(codec.startsWith("mp4a")?"AAC":codec.toUpperCase(Locale.ROOT))
                +(language.isEmpty()?"":" · "+language)+(drc?" · DRC":"");
            String key=label+detail;
            if (!uniqueA.containsKey(key)) uniqueA.put(key,obj("selector",id,"mode","audio","label",label,
                "ext",ext,"bytes",bytes(f),"rank",rate(f),"detail",detail));
        }
        if (uniqueA.isEmpty()) {
            for (JSONObject f:videos) if (present(f,"acodec")) {
                uniqueA.put("extract",obj("selector",f.getString("format_id"),"mode","extract","label","Original audio",
                    "ext","","bytes",0,"rank",0,"detail","Extract audio from video")); break;
            }
        }
        if (uniqueV.isEmpty() && uniqueA.isEmpty()) throw new IllegalArgumentException("YouTube returned no downloadable audio or video.");
        List<JSONObject> v=new ArrayList<>(uniqueV.values()),a=new ArrayList<>(uniqueA.values());
        Comparator<JSONObject> byQuality=Comparator.comparingInt((JSONObject f)->f.optInt("rank")).thenComparingInt(f->f.optInt("fps")).reversed();
        v.sort(byQuality); a.sort(byQuality);
        boolean social=SocialUrl.supported(url);
        String preview=social?Social.thumb(raw.optString("thumbnail")):"https://i.ytimg.com/vi/"+url.substring(url.length()-11)+"/mqdefault.jpg";
        return obj("url",url,"title",raw.optString("title",social?"Video post":"YouTube video"),"channel",raw.optString("channel",raw.optString("uploader","")),
            "duration",raw.optInt("duration",0),"thumbnail",preview,
            "video",new JSONArray(v),"audio",new JSONArray(a));
    }
}
