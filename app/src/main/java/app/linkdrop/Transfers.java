package app.linkdrop;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import org.json.*;
import java.io.File;
import java.util.UUID;

final class Transfers {
    private static JSONArray rows;
    private static int progress=-1;
    private static String phase="";
    static synchronized void init(Context ctx) {
        if (rows!=null) return;
        try {rows=new JSONArray(ctx.getSharedPreferences("downloads",0).getString("rows","[]"));}
        catch (JSONException e) {rows=new JSONArray();}
        for (int i=0;i<rows.length();i++) {
            JSONObject j=rows.optJSONObject(i);
            if (j==null) continue;
            String state=j.optString("state");
            if ("active".equals(state)||"queued".equals(state)) {
                boolean completed=false;
                String raw=j.optString("uri","");
                if (!raw.isEmpty()) {
                    Uri uri=Uri.parse(raw);
                    try (Cursor c=ctx.getContentResolver().query(uri,new String[]{MediaStore.Downloads.IS_PENDING},null,null,null)) {
                        completed=c!=null&&c.moveToFirst()&&c.getInt(0)==0;
                        if (!completed) ctx.getContentResolver().delete(uri,null,null);
                    } catch (RuntimeException ignored) { }
                }
                put(j,"state",completed?"done":"failed");
                put(j,"message",completed?"":"Download interrupted. Tap retry to start again.");
                if (!completed) j.remove("uri");
            }
        }
        Engine.remove(new File(ctx.getCacheDir(),"jobs"));
        save(ctx);
    }
    private static void put(JSONObject j,String key,Object val) {
        try {j.put(key,val);} catch(JSONException e) {throw new IllegalStateException(e);}
    }
    private static void save(Context ctx) {
        ctx.getSharedPreferences("downloads",0).edit().putString("rows",rows.toString()).commit();
    }
    private static JSONObject newJob(JSONObject media,JSONObject option) throws JSONException {
        return Video.obj("id",UUID.randomUUID().toString(),"url",media.getString("url"),"title",option.has("track")?option.getJSONObject("track").getString("title"):media.getString("title"),
            "option",new JSONObject(option.toString()),"state","queued","time",System.currentTimeMillis());
    }
    static synchronized JSONObject add(Context ctx,JSONObject media,JSONObject option) throws JSONException {
        init(ctx);JSONObject job=newJob(media,option);rows.put(job);save(ctx);return job;
    }
    static synchronized void addBatch(Context ctx,JSONObject media,java.util.List<JSONObject> options)throws JSONException {
        init(ctx);
        // Validate the whole batch before mutating the queue, then persist once.
        java.util.ArrayList<JSONObject> prepared=new java.util.ArrayList<>();
        for(JSONObject option:options)prepared.add(newJob(media,option));
        for(JSONObject job:prepared)rows.put(job);
        save(ctx);
    }
    static synchronized JSONObject get(String id) {
        for (int i=0;i<rows.length();i++) {JSONObject j=rows.optJSONObject(i); if(j.optString("id").equals(id)) return j;}
        return null;
    }
    static synchronized JSONObject claim(Context ctx) {
        for (int i=0;i<rows.length();i++) {
            JSONObject j=rows.optJSONObject(i);
            if (j.optString("state").equals("queued")) {
                put(j,"state","active"); save(ctx); progress=-1; phase="Preparing"; return j;
            }
        }
        return null;
    }
    static synchronized boolean retry(Context ctx,String id) {
        JSONObject j=get(id);
        if (j==null||!(j.optString("state").equals("failed")||j.optString("state").equals("canceled"))) return false;
        put(j,"state","queued"); j.remove("message"); save(ctx); return true;
    }
    static synchronized void state(Context ctx,String id,String state,String message) {
        JSONObject j=get(id); if (j==null) return;
        put(j,"state",state); put(j,"message",message); save(ctx);
    }
    static synchronized void uri(Context ctx,String id,Uri uri) {
        JSONObject j=get(id); if (uri==null) j.remove("uri"); else put(j,"uri",uri.toString()); save(ctx);
    }
    static synchronized void progress(int pct,String text) { progress=pct; phase=text; }
    static synchronized String snapshot() throws JSONException {
        return Video.obj("jobs",rows,"percent",progress,"phase",phase).toString();
    }
}
