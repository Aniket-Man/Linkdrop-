package app.linkdrop;
import android.content.Context;
import org.json.*;
import java.util.*;

/** User-initiated refresh of public Spotify playlists. Never delete removed songs. */
final class PlaylistSync{
    private static boolean valid(String url){return url!=null&&url.matches("https://open\\.spotify\\.com/playlist/[A-Za-z0-9]{22}");}
    private static JSONObject read(Context ctx){try{return new JSONObject(ctx.getSharedPreferences("saved-playlists",0).getString("v1","{}"));}catch(Exception ex){return new JSONObject();}}
    static synchronized void remember(Context ctx,String url,String title,String quality,JSONObject extras){
        if(!valid(url)||!AudioQuality.valid(quality))return;
        try{
            JSONObject all=read(ctx);
            all.put(url,Video.obj("url",url,"title",title,"quality",quality,"extras",new JSONObject(extras.toString()),"savedAt",System.currentTimeMillis()));
            while(all.length()>50){String oldest=null;long at=Long.MAX_VALUE;Iterator<String> keys=all.keys();while(keys.hasNext()){String key=keys.next();long t=all.getJSONObject(key).optLong("savedAt");if(t<at){at=t;oldest=key;}}if(oldest==null)break;all.remove(oldest);}
            ctx.getSharedPreferences("saved-playlists",0).edit().putString("v1",all.toString()).apply();
        }catch(Exception ignored){}
    }
    static synchronized JSONObject get(Context ctx,String url){return valid(url)?read(ctx).optJSONObject(url):null;}
    static synchronized JSONArray list(Context ctx){
        JSONObject all=read(ctx);JSONArray result=new JSONArray();Iterator<String> keys=all.keys();while(keys.hasNext()){JSONObject saved=all.optJSONObject(keys.next());if(saved!=null)result.put(saved);}return result;
    }
}
