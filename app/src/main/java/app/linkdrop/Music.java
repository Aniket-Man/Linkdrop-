package app.linkdrop;

import android.content.Context;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Public metadata only. Spotify URLs are identifiers, not downloadable media URLs. */
final class Music {
    private static final Pattern LINK=Pattern.compile("(?i)(?<![\\w.@/-])(?:https?://)?open\\.spotify\\.com/(?:intl-[a-z-]+/)?(track|album|playlist)/([A-Za-z0-9]{22})(?![A-Za-z0-9])");
    static String url(String s) {
        if(s==null||s.length()>16384)return null;
        Matcher m=LINK.matcher(s);return m.find()?"https://open.spotify.com/"+m.group(1).toLowerCase(Locale.ROOT)+"/"+m.group(2):null;
    }
    static boolean isMusic(String s){return s!=null&&s.startsWith("https://open.spotify.com/");}
    private static String enc(String s)throws Exception{return URLEncoder.encode(s,"UTF-8");}
    private static String get(String url, Engine.Task task)throws Exception {
        task.check(); HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(7000);c.setReadTimeout(9000);
        c.setRequestProperty("User-Agent","LinkDrop/1.2 (https://github.com/Aniket-Man/Linkdrop-)");
        try {if(c.getResponseCode()!=200)throw new IOException("Metadata service unavailable (HTTP "+c.getResponseCode()+").");
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){task.check();if(out.size()+n>3_000_000)throw new IOException("Metadata response too large.");out.write(b,0,n);}return out.toString("UTF-8");}
        }finally{c.disconnect();}
    }
    private static JSONObject entity(String html)throws Exception{
        Matcher m=Pattern.compile("<script\\b[^>]*id=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>",Pattern.DOTALL|Pattern.CASE_INSENSITIVE).matcher(html);
        if(!m.find())throw new IOException("Spotify did not expose track details for this link.");
        JSONObject p=new JSONObject(m.group(1)).optJSONObject("props");
        JSONObject page=p==null?null:p.optJSONObject("pageProps");
        JSONObject state=page==null?null:page.optJSONObject("state");
        JSONObject data=state==null?null:state.optJSONObject("data");
        JSONObject e=data==null?null:data.optJSONObject("entity");
        if(e==null)throw new IOException("Spotify metadata layout changed or the playlist is unavailable.");return e;
    }
    private static String norm(String s){return Normalizer.normalize(s,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+"," ").trim();}
    private static boolean contains(String a,String b){return !b.isEmpty()&&(" "+norm(a)+" ").contains(" "+norm(b)+" ");}
    private static JSONObject track(JSONObject e)throws Exception{
        String title=e.optString("title",e.optString("name","")).trim(),artist=e.optString("subtitle","").trim();
        if(artist.isEmpty()){
            JSONArray a=e.optJSONArray("artists");if(a!=null&&a.length()>0&&a.optJSONObject(0)!=null)artist=a.optJSONObject(0).optString("name","");
        }
        if(title.isEmpty()||artist.isEmpty())return null;
        long ms=e.optLong("duration",e.optLong("durationMs",0));
        String uri=e.optString("uri",""),trackUrl=uri.matches("spotify:track:[A-Za-z0-9]{22}")?"https://open.spotify.com/track/"+uri.substring(14):"";
        return Video.obj("title",title,"artist",artist,"duration",ms/1000,"album",e.optString("albumName",""),"trackUrl",trackUrl);
    }
    static JSONObject inspect(String url,Engine.Task task)throws Exception{
        String path=URI.create(url).getPath(); JSONObject e=entity(get("https://open.spotify.com/embed"+path,task));
        JSONArray tracks=new JSONArray();boolean single=path.startsWith("/track/");
        if(single){JSONObject t=track(e);if(t!=null){t.put("trackUrl",url);tracks.put(t);}}else{
            JSONArray items=e.optJSONArray("trackList");if(items!=null)for(int i=0;i<Math.min(items.length(),500);i++){JSONObject item=items.optJSONObject(i);if(item==null||item.optBoolean("isPlayable",true)==false)continue;JSONObject t=track(item);if(t!=null)tracks.put(t);}
        }
        if(tracks.length()==0)throw new IOException("Spotify did not provide usable song details. Try an individual public track link.");
        String title=single?tracks.getJSONObject(0).getString("title"):e.optString("title",e.optString("name","Spotify collection"));
        String artwork="";try{JSONObject o=new JSONObject(get("https://open.spotify.com/oembed?url="+enc(url),task));String a=o.optString("thumbnail_url");if(a.matches("https://i\\.scdn\\.co/image/[A-Za-z0-9]+"))artwork=a;}catch(InterruptedException ex){throw ex;}catch(Exception ignored){}
        JSONArray options=new JSONArray();for(int i=0;i<tracks.length();i++){
            JSONObject t=tracks.getJSONObject(i);if(single&&!artwork.isEmpty())t.put("artwork",artwork);
            options.put(Video.obj("selector","bestaudio/best","mode","music","label",t.getString("title"),"detail",t.getString("artist"),"ext","","bytes",0,"track",t));
        }
        if(options.length()>1)options.put(Video.obj("mode","batch","label","Download all "+options.length()+" listed tracks","detail","Queued individually","ext","","bytes",0));
        return Video.obj("url",url,"title",title,"channel",single?tracks.getJSONObject(0).getString("artist"):tracks.length()+" tracks listed (may be partial)","duration",single?tracks.getJSONObject(0).optLong("duration"):0,"thumbnail",artwork,"video",new JSONArray(),"audio",options,"musicQualities",new JSONArray(Arrays.asList(AudioQuality.IDS)));
    }
    // Rate-limited enrichment only when duration is missing; never substitute a different song.
    private static long lastApple,lastMB;
    private static synchronized void rateLimit(boolean apple)throws InterruptedException{
        long now=android.os.SystemClock.elapsedRealtime(),last=apple?lastApple:lastMB;
        long wait=(apple?3200:1100)-(now-last);if(wait>0)Thread.sleep(wait);
        if(apple)lastApple=android.os.SystemClock.elapsedRealtime();else lastMB=android.os.SystemClock.elapsedRealtime();
    }
    static void enrich(JSONObject t,Engine.Task task)throws Exception{
        if(t.optLong("duration")>0)return;
        String title=t.getString("title"),artist=t.getString("artist");
        try{rateLimit(true);JSONArray hits=new JSONObject(get("https://itunes.apple.com/search?entity=song&limit=5&term="+enc(artist+" "+title),task)).optJSONArray("results");
            if(hits!=null)for(int i=0;i<hits.length();i++){JSONObject h=hits.optJSONObject(i);if(h!=null&&norm(h.optString("trackName")).equals(norm(title))&&norm(h.optString("artistName")).equals(norm(artist))&&h.optLong("trackTimeMillis")>0){t.put("duration",h.getLong("trackTimeMillis")/1000);if(t.optString("album").isEmpty())t.put("album",h.optString("collectionName"));return;}}
        }catch(InterruptedException ex){throw ex;}catch(Exception ignored){}
        try{rateLimit(false);String q=title.replaceAll("[^\\p{L}\\p{N} ]"," ")+" AND artist:"+artist.replaceAll("[^\\p{L}\\p{N} ]"," ");
            JSONArray hits=new JSONObject(get("https://musicbrainz.org/ws/2/recording/?fmt=json&limit=5&query="+enc(q),task)).optJSONArray("recordings");
            if(hits!=null)for(int i=0;i<hits.length();i++){JSONObject h=hits.optJSONObject(i);if(h==null||!norm(h.optString("title")).equals(norm(title)))continue;JSONArray ac=h.optJSONArray("artist-credit");JSONObject a=ac==null?null:ac.optJSONObject(0);if(a!=null&&norm(a.optString("name")).equals(norm(artist))&&h.optLong("length")>0){t.put("duration",h.getLong("length")/1000);return;}}
        }catch(InterruptedException ex){throw ex;}catch(Exception ignored){}
    }
    static File cover(JSONObject track,File folder,Engine.Task task)throws Exception{
        String art=track.optString("artwork"),url=track.optString("trackUrl");
        if(art.isEmpty()&&url.matches("https://open\\.spotify\\.com/track/[A-Za-z0-9]{22}")){
            try{art=new JSONObject(get("https://open.spotify.com/oembed?url="+enc(url),task)).optString("thumbnail_url");}catch(InterruptedException e){throw e;}catch(Exception ignored){}
        }
        if(!art.matches("https://i\\.scdn\\.co/image/[A-Za-z0-9]+"))return null;
        task.check();HttpURLConnection c=(HttpURLConnection)new URL(art).openConnection();c.setInstanceFollowRedirects(false);c.setConnectTimeout(5000);c.setReadTimeout(7000);
        File f=new File(folder,"cover.img");
        try{if(c.getResponseCode()!=200)return null;try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(f)){byte[] b=new byte[8192];int n,total=0;while((n=in.read(b))!=-1){task.check();total+=n;if(total>3_000_000)throw new IOException("Artwork too large");out.write(b,0,n);}}
            return f;
        }catch(InterruptedException e){f.delete();throw e;}catch(Exception e){f.delete();return null;}finally{c.disconnect();}
    }
    /** Use the known artist and title, then compare candidate metadata. Do not guess if uncertain. */
    static boolean matches(JSONObject t,JSONObject candidate){
        String title=t.optString("title"),artist=t.optString("artist"),ct=candidate.optString("title"),author=candidate.optString("channel",candidate.optString("uploader",""));
        if(!contains(ct,title)||!(contains(ct,artist)||contains(author,artist)))return false;
        for(String word:Arrays.asList("cover","karaoke","reaction","remix","live","slowed","sped up","instrumental"))if(contains(ct,word)&&!contains(title,word))return false;
        long d=t.optLong("duration"),actual=candidate.optLong("duration");return d<=0||actual<=0||Math.abs(d-actual)<=Math.max(8,d/20);
    }
    static String resolve(Context ctx,Engine.Task task,JSONObject t)throws Exception{
        enrich(t,task);String artist=t.getString("artist"),title=t.getString("title");
        JSONObject search=new JSONObject(Engine.run(ctx,task,Arrays.asList("--flat-playlist","--dump-single-json","--skip-download","--","ytsearch5:"+artist+" "+title+" official audio"),null));
        JSONArray entries=search.optJSONArray("entries");if(entries!=null)for(int i=0;i<entries.length();i++){
            JSONObject c=entries.optJSONObject(i);if(c!=null&&matches(t,c)&&c.optString("id").matches("[A-Za-z0-9_-]{11}"))return "https://www.youtube.com/watch?v="+c.getString("id");
        }
        throw new IOException("No confident audio match. Try a permitted direct YouTube link instead.");
    }
}
