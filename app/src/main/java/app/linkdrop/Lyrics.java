package app.linkdrop;
import android.content.Context;
import org.json.*;
import java.io.*;
import java.net.*;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Source tags first; public API only for missing lyrics. Reject ambiguous versions. */
final class Lyrics {
    private static long lastRequest;
    private static final Pattern TIMESTAMP=Pattern.compile("\\[\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?\\]");
    private static final Map<String,JSONObject> cache=new LinkedHashMap<String,JSONObject>(16,.75f,true){
        protected boolean removeEldestEntry(Map.Entry<String,JSONObject> entry){return size()>24;}
    };
    private static String norm(String s){return Normalizer.normalize(s,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}\\p{M}]+"," ").trim();}
    private static String enc(String s)throws Exception{return URLEncoder.encode(s,"UTF-8");}
    private static synchronized void waitTurn(Engine.Task task)throws Exception{
        long now=android.os.SystemClock.elapsedRealtime(),wait=1200-(now-lastRequest);
        if(wait>0)Thread.sleep(wait);task.check();lastRequest=android.os.SystemClock.elapsedRealtime();
    }
    private static String field(JSONObject j,String k){return j.isNull(k)?"":j.optString(k,"").trim();}
    static String plainFromLrc(String lrc){
        StringBuilder out=new StringBuilder();
        for(String line:lrc.split("\\r?\\n")){
            if(!TIMESTAMP.matcher(line).find())continue;
            String text=TIMESTAMP.matcher(line).replaceAll("").trim();
            if(!text.isEmpty()){if(out.length()>0)out.append('\n');out.append(text);}
        }
        return out.toString();
    }
    private static JSONObject result(String plain,String synced,String source)throws JSONException{
        if(plain.isEmpty()&&!synced.isEmpty())plain=plainFromLrc(synced);
        if(plain.length()>50000||synced.length()>60000||(plain.isEmpty()&&synced.isEmpty()))return null;
        return Video.obj("plain",plain,"synced",synced,"source",source);
    }
    private static Object request(String path,Engine.Task task)throws Exception{
        waitTurn(task);
        HttpURLConnection c=(HttpURLConnection)new URL("https://lrclib.net"+path).openConnection();
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(5000);c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent","LinkDrop/1.3.3 (https://github.com/Aniket-Man/Linkdrop-)");
        c.setRequestProperty("Accept","application/json");
        try{
            int status=c.getResponseCode();if(status==404)return null;
            if(status==429)throw new IOException("Lyrics service busy. Try later.");
            if(status!=200)throw new IOException("Lyrics service unavailable");
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=c.getInputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){task.check();if(out.size()+n>2000000)throw new IOException("Lyrics response too large");out.write(b,0,n);}}
            return new JSONTokener(out.toString("UTF-8")).nextValue();
        }finally{c.disconnect();}
    }
    static boolean matches(JSONObject track,JSONObject hit,long duration){
        return duration>0&&!hit.optBoolean("instrumental")&&
            norm(track.optString("title")).equals(norm(hit.optString("trackName")))&&
            norm(track.optString("artist")).equals(norm(hit.optString("artistName")))&&
            Math.abs(duration-hit.optDouble("duration",-999))<=4;
    }
    private static JSONObject pick(JSONObject track,Object response,long duration)throws JSONException{
        JSONArray hits=response instanceof JSONArray?(JSONArray)response:new JSONArray();
        if(response instanceof JSONObject)hits.put(response);
        JSONObject best=null;int bestScore=Integer.MIN_VALUE;boolean ambiguous=false;
        for(int i=0;i<Math.min(50,hits.length());i++){
            JSONObject hit=hits.optJSONObject(i);if(hit==null||!matches(track,hit,duration))continue;
            JSONObject candidate=result(field(hit,"plainLyrics"),field(hit,"syncedLyrics"),"LRCLIB");if(candidate==null)continue;
            int score=(int)(20-4*Math.abs(duration-hit.optDouble("duration")));
            if(!track.optString("album").isEmpty()&&norm(track.optString("album")).equals(norm(hit.optString("albumName"))))score+=30;
            if(!candidate.optString("synced").isEmpty())score+=2;
            if(score>bestScore){best=candidate;bestScore=score;ambiguous=false;}
            else if(score==bestScore&&best!=null&&!norm(best.optString("plain")).equals(norm(candidate.optString("plain"))))ambiguous=true;
        }
        return ambiguous?null:best;
    }
    static JSONObject lookup(Context ctx,Engine.Task task,File audio,JSONObject track,boolean wantSynced,String selectedSource)throws Exception{
        JSONObject primary=null;
        try{primary=lookup(ctx,task,audio,track,wantSynced);}catch(Exception ex){task.check();}
        if(primary!=null)return primary;
        if(selectedSource==null||!selectedSource.matches("https://www\\.youtube\\.com/watch\\?v=[A-Za-z0-9_-]{11}"))return null;
        try{
            JSONArray items=Engine.catalogue(ctx,task,selectedSource.substring(selectedSource.length()-11),"lyrics").optJSONArray("items");
            JSONObject hit=items==null?null:items.optJSONObject(0);
            return hit==null?null:result(hit.optString("plain"),"",hit.optString("source","YouTube Music"));
        }catch(Exception ex){task.check();return null;}
    }
    static JSONObject lookup(Context ctx,Engine.Task task,File audio,JSONObject track,boolean wantSynced)throws Exception{
        JSONObject local=null;long duration=track.optLong("duration");
        try{
            JSONObject info=Engine.localLyricsInfo(ctx,task,audio);
            if(duration<=0)duration=Math.round(info.optDouble("duration",0));
            local=result(field(info,"plain"),field(info,"synced"),"Audio file");
        }catch(Exception e){task.check();}
        if(local!=null&&(!wantSynced||!local.optString("synced").isEmpty()))return local;
        if(duration<=0||duration>3600)return local;
        String key=norm(track.optString("title"))+"|"+norm(track.optString("artist"))+"|"+norm(track.optString("album"))+"|"+duration;
        JSONObject best; synchronized(cache){best=cache.get(key);}
        if(best==null){
            String query="track_name="+enc(track.getString("title"))+"&artist_name="+enc(track.getString("artist"));
            String album=track.optString("album");
            String exact="/api/get?"+query+"&duration="+duration+(album.isEmpty()?"":"&album_name="+enc(album));
            try{
                best=pick(track,request(exact,task),duration);
                if(best==null||wantSynced&&best.optString("synced").isEmpty()){
                    JSONObject found=pick(track,request("/api/search?"+query,task),duration);
                    if(found!=null&&(best==null||!found.optString("synced").isEmpty()))best=found;
                }
            }catch(Exception e){task.check();if(local!=null)return local;if(best==null)throw e;}
            if(best!=null)synchronized(cache){cache.put(key,best);}
        }
        if(local!=null){
            if(best!=null&&local.optString("synced").isEmpty()&&!best.optString("synced").isEmpty()&&norm(local.optString("plain")).equals(norm(best.optString("plain"))))
                return result(local.optString("plain"),best.optString("synced"),"Audio file + LRCLIB");
            return local;
        }
        return best;
    }
}
