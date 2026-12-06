package app.linkdrop;
import android.content.Context;
import org.json.*;
import java.util.*;

/** Small bounded in-memory cache; never cache signed media URLs or failed searches. */
final class MusicCatalogue {
    private static final long TTL=5*60*1000L;
    private static final class Hit {
        final String raw; final long time;
        Hit(String raw){this.raw=raw;time=android.os.SystemClock.elapsedRealtime();}
    }
    private static final LinkedHashMap<String,Hit> cache=new LinkedHashMap<String,Hit>(16,.75f,true){
        protected boolean removeEldestEntry(Map.Entry<String,Hit> entry){return size()>24;}
    };
    static boolean validKind(String kind){return Arrays.asList("all","home","songs","videos","albums","artists","playlists","album","artist","playlist","lyrics").contains(kind);}
    static JSONArray search(Context ctx,Engine.Task task,String query,String kind)throws Exception{
        task.check();String key=kind+"|"+(kind.endsWith("s")&&!"lyrics".equals(kind)?query.trim().toLowerCase(Locale.ROOT):query.trim());
        synchronized(cache){
            Hit h=cache.get(key);
            if(h!=null&&android.os.SystemClock.elapsedRealtime()-h.time<TTL)return new JSONArray(h.raw);
            cache.remove(key);
        }
        JSONArray items=Engine.catalogue(ctx,task,query.trim(),kind).optJSONArray("items");
        if(items==null)throw new java.io.IOException("Music catalogue returned no results.");
        task.check();synchronized(cache){cache.put(key,new Hit(items.toString()));}
        return items;
    }
    static String match(Context ctx,Engine.Task task,JSONObject track)throws Exception{
        String title=track.optString("title"),artist=track.optString("artist"),album=track.optString("album");
        String query=(title+" "+artist).trim();if(query.length()>300)return null;
        JSONArray hits=search(ctx,task,query,"songs");JSONObject best=null;int bestScore=-1;boolean ambiguous=false;
        for(int i=0;i<hits.length();i++){
            JSONObject c=hits.optJSONObject(i);if(c==null||!c.optString("id").matches("[A-Za-z0-9_-]{11}"))continue;
            int score=MatchFallback.score(title,artist,track.optLong("duration"),c.optString("title"),c.optString("artist"),c.optLong("duration"));
            if(score<80)continue;
            if(!album.isEmpty()&&MatchFallback.norm(album).equals(MatchFallback.norm(c.optString("album"))))score+=8;
            if(score>bestScore+4){best=c;bestScore=score;ambiguous=false;}
            else if(Math.abs(score-bestScore)<=4&&best!=null&&!MatchFallback.sameRecording(best.optString("title"),c.optString("title"),artist,best.optLong("duration"),c.optLong("duration")))ambiguous=true;
        }
        return best!=null&&!ambiguous?"https://www.youtube.com/watch?v="+best.optString("id"):null;
    }
    private MusicCatalogue(){}
}
