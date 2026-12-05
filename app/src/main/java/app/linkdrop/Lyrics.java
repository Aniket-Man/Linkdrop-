package app.linkdrop;
import android.content.Context;
import org.json.*;
import java.io.*;
import java.net.*;
import java.text.Normalizer;
import java.util.Locale;

/** Direct/local lyrics first, optional public lookup only if none were found. */
final class Lyrics {
    private static long lastRequest;
    private static String norm(String s){return Normalizer.normalize(s,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+"," ").trim();}
    private static String enc(String s)throws Exception{return URLEncoder.encode(s,"UTF-8");}
    private static synchronized void waitTurn(Engine.Task task)throws Exception{
        long now=android.os.SystemClock.elapsedRealtime(),wait=1200-(now-lastRequest);
        if(wait>0)Thread.sleep(wait);task.check();lastRequest=android.os.SystemClock.elapsedRealtime();
    }
    static JSONObject lookup(Context ctx,Engine.Task task,File audio,JSONObject track)throws Exception{
        String direct=track.optString("lyrics");
        if(direct.isEmpty())try{direct=Engine.localLyrics(ctx,task,audio);}catch(Exception e){task.check();}
        if(!direct.isEmpty()&&direct.length()<=50000)return Video.obj("plain",direct,"synced","");
        long duration=track.optLong("duration");
        if(duration<=0)return null; // No guessing without duration.
        waitTurn(task);
        String endpoint="https://lrclib.net/api/get?track_name="+enc(track.getString("title"))+"&artist_name="+enc(track.getString("artist"))+"&duration="+duration;
        if(!track.optString("album").isEmpty())endpoint+="&album_name="+enc(track.optString("album"));
        HttpURLConnection c=(HttpURLConnection)new URL(endpoint).openConnection();c.setInstanceFollowRedirects(false);c.setConnectTimeout(5000);c.setReadTimeout(7000);c.setRequestProperty("User-Agent","LinkDrop/1.2.4 (https://github.com/Aniket-Man/Linkdrop-)");
        try{if(c.getResponseCode()!=200)return null;ByteArrayOutputStream out=new ByteArrayOutputStream();try(InputStream in=c.getInputStream()){byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){task.check();if(out.size()+n>160000)return null;out.write(b,0,n);}}
            JSONObject hit=new JSONObject(out.toString("UTF-8"));
            if(!norm(track.optString("title")).equals(norm(hit.optString("trackName")))||!norm(track.optString("artist")).equals(norm(hit.optString("artistName")))||Math.abs(duration-hit.optDouble("duration",-999))>4||hit.optBoolean("instrumental"))return null;
            String plain=hit.isNull("plainLyrics")?"":hit.optString("plainLyrics"),synced=hit.isNull("syncedLyrics")?"":hit.optString("syncedLyrics");
            if(plain.length()>50000||synced.length()>60000||(plain.isEmpty()&&synced.isEmpty()))return null;
            return Video.obj("plain",plain,"synced",synced);
        }finally{c.disconnect();}
    }
}
