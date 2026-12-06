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
    private static final java.util.Map<String,JSONObject> progress=new java.util.HashMap<>();
    static synchronized void init(Context ctx) {
        if (rows!=null) return;
        try {rows=new JSONArray(ctx.getSharedPreferences("downloads",0).getString("rows","[]"));}
        catch (JSONException e) {rows=new JSONArray();}
        for (int i=0;i<rows.length();i++) {
            JSONObject j=rows.optJSONObject(i);
            if (j==null) continue;
            String state=j.optString("state");
            if ("active".equals(state)||"queued".equals(state)||"canceling".equals(state)) {
                boolean completed=false;
                String raw=j.optString("uri","");
                if (!raw.isEmpty()) {
                    Uri uri=Uri.parse(raw);
                    try (Cursor c=ctx.getContentResolver().query(uri,new String[]{MediaStore.Downloads.IS_PENDING},null,null,null)) {
                        completed=c!=null&&c.moveToFirst()&&c.getInt(0)==0;
                        if (!completed) ctx.getContentResolver().delete(uri,null,null);
                    } catch (RuntimeException ignored) { }
                }
                put(j,"state",completed?"done":"canceling".equals(state)?"canceled":"queued");
                put(j,"message",completed?"":"canceling".equals(state)?"Download canceled.":"Queued after interruption; download will restart.");
                if (!completed) j.remove("uri");
            }
        }
        File jobs=new File(ctx.getCacheDir(),"jobs");File[] dirs=jobs.listFiles();
        if(dirs!=null)for(File dir:dirs){
            JSONObject j=get(dir.getName());String state=j==null?"":j.optString("state");
            if(!("queued".equals(state)||("failed".equals(state)&&j.optString("message").contains("(LD-NETWORK)")))||!ResumeFiles.retain(dir))Engine.remove(dir);
        }
        save(ctx);
    }
    private static void put(JSONObject j,String key,Object val) {
        try {j.put(key,val);} catch(JSONException e) {throw new IllegalStateException(e);}
    }
    private static void save(Context ctx) {
        ctx.getSharedPreferences("downloads",0).edit().putString("rows",rows.toString()).commit();
    }
    private static JSONObject newJob(JSONObject media,JSONObject option) throws JSONException {
        return Video.obj("id",UUID.randomUUID().toString(),"url",option.optString("catalogueSource",media.getString("url")),"title",option.has("track")?option.getJSONObject("track").getString("title"):option.optString("itemTitle",media.getString("title")),
            "channel",media.optString("channel"),"option",new JSONObject(option.toString()),"state","queued","time",System.currentTimeMillis(),"thumbnail",option.has("catalogueSource")?option.optString("itemThumbnail"):option.optJSONObject("track")!=null?option.getJSONObject("track").optString("artwork"):option.optString("itemThumbnail",media.optString("thumbnail")));
    }
    private static boolean readable(Context ctx,JSONObject row){
        String raw=row.optString("uri");if(raw.isEmpty())return false;
        Uri uri=Uri.parse(raw);if(!"content".equals(uri.getScheme()))return false;
        try(android.os.ParcelFileDescriptor fd=ctx.getContentResolver().openFileDescriptor(uri,"r")){
            return fd!=null&&fd.getStatSize()>0;
        }catch(Exception ex){return false;}
    }
    private static JSONObject duplicate(Context ctx,JSONObject candidate){
        JSONObject option=candidate.optJSONObject("option");if(option==null)return null;
        JSONObject track=option.optJSONObject("track");
        String source=track==null?candidate.optString("url"):track.optString("trackUrl",candidate.optString("url"));
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);if(row==null)continue;String state=row.optString("state");
            if(!"active".equals(state)&&!"queued".equals(state)&&!"done".equals(state)&&!"canceling".equals(state))continue;
            JSONObject existing=row.optJSONObject("option");if(existing==null)continue;JSONObject existingTrack=existing.optJSONObject("track");
            String other=existingTrack==null?row.optString("url"):existingTrack.optString("trackUrl",row.optString("url"));
            if(!source.isEmpty()&&source.equals(other)&&candidate.optString("title").equals(row.optString("title"))&&option.optString("mode").equals(existing.optString("mode"))&&option.optString("quality").equals(existing.optString("quality"))&&option.optString("selector").equals(existing.optString("selector"))&&option.optString("label").equals(existing.optString("label"))&&option.optString("extras").equals(existing.optString("extras"))&&option.optString("caption").equals(existing.optString("caption"))&&(!"done".equals(state)||readable(ctx,row)&&!row.optString("message").contains("Requested conversion unavailable")))return row;
        }return null;
    }
    static synchronized JSONObject add(Context ctx,JSONObject media,JSONObject option) throws JSONException {
        init(ctx);JSONObject job=newJob(media,option);JSONObject existing=duplicate(ctx,job);if(existing!=null)return existing;rows.put(job);save(ctx);return job;
    }
    static synchronized int addBatch(Context ctx,JSONObject media,java.util.List<JSONObject> options)throws JSONException {
        init(ctx);
        // Validate the whole batch before mutating the queue, then persist once.
        java.util.ArrayList<JSONObject> prepared=new java.util.ArrayList<>();
        for(JSONObject option:options)prepared.add(newJob(media,option));
        int added=0;for(JSONObject job:prepared)if(duplicate(ctx,job)==null){rows.put(job);added++;}
        save(ctx);return added;
    }
    static synchronized JSONObject get(String id) {
        for (int i=0;i<rows.length();i++) {JSONObject j=rows.optJSONObject(i); if(j.optString("id").equals(id)) return j;}
        return null;
    }
    static synchronized void failQueuedForRateLimit(Context ctx){
        boolean changed=false;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row!=null&&"queued".equals(row.optString("state"))){
                put(row,"state","failed");put(row,"message","YouTube returned a rate limit. Not attempted. Retry this download later. (LD-RATE)");changed=true;
            }
        }
        if(changed)save(ctx);
    }
    static synchronized JSONObject claim(Context ctx,java.util.Set<String> excluded) {
        for (int i=0;i<rows.length();i++) {
            JSONObject j=rows.optJSONObject(i);
            if (j.optString("state").equals("queued")&&!excluded.contains(j.optString("id"))) {
                put(j,"state","active");j.remove("message");j.remove("summary");progress.remove(j.optString("id")); save(ctx); progress(j.optString("id"),-1,"Preparing","","",""); return j;
            }
        }
        return null;
    }
    static synchronized boolean retryWithSource(Context ctx,String id,String source){
        JSONObject j=get(id);
        if(j==null||!"failed".equals(j.optString("state"))||!j.optString("message").contains("(LD-MATCH)"))return false;
        JSONObject option=j.optJSONObject("option");
        if(option==null||!"music".equals(option.optString("mode")))return false;
        if(source==null||!source.matches("https://www\\.youtube\\.com/watch\\?v=[A-Za-z0-9_-]{11}"))return false;
        put(option,"manualSource",source);return retry(ctx,id);
    }
    static synchronized boolean retry(Context ctx,String id) {
        JSONObject j=get(id);
        if (j==null||j.optString("url").equals("local:whatsapp")||!(j.optString("state").equals("failed")||j.optString("state").equals("canceled"))) return false;
        put(j,"state","queued"); j.remove("message");j.remove("assets");j.remove("summary");j.remove("matchSuggestions"); save(ctx); return true;
    }
    static synchronized void state(Context ctx,String id,String state,String message) {
        JSONObject j=get(id); if (j==null) return;
        put(j,"state",state); put(j,"message",message); if(!"active".equals(state))progress.remove(id); save(ctx);
    }
    static synchronized void repaired(Context ctx,String id,Uri uri,JSONObject report){
        JSONObject j=get(id);if(j==null)return;put(j,"uri",uri.toString());put(j,"assets",report);put(j,"message","Lyrics repaired in a new copy. Original audio retained.");save(ctx);
    }
    static synchronized void matchSuggestions(Context ctx,String id,JSONArray items){
        JSONObject j=get(id);if(j!=null){put(j,"matchSuggestions",items);save(ctx);}
    }
    static synchronized void summary(Context ctx,String id,JSONObject summary){
        JSONObject j=get(id);if(j!=null){put(j,"summary",summary);save(ctx);}
    }
    static synchronized void artwork(Context ctx,String id,String url){
        if(!Music.artworkUrl(url))return;
        JSONObject job=get(id);if(job==null||!"active".equals(job.optString("state")))return;
        JSONObject option=job.optJSONObject("option");
        if(option==null||!"music".equals(option.optString("mode")))return;
        JSONObject track=option.optJSONObject("track");if(track==null)return;
        if(url.equals(job.optString("thumbnail"))&&url.equals(track.optString("artwork")))return;
        put(job,"thumbnail",url);put(track,"artwork",url);save(ctx);
    }
    static synchronized void assets(Context ctx,String id,JSONObject report){
        JSONObject j=get(id);if(j==null)return;put(j,"assets",report);save(ctx);
    }
    static synchronized void addSavedStatus(Context ctx,String id,String title,String mime,Uri uri,long bytes)throws JSONException{
        init(ctx);String jobId="status-"+id;JSONObject existing=get(jobId);
        JSONObject option=Video.obj("mode",mime.startsWith("video/")?"statusVideo":"statusPhoto","label","Original","platform","whatsapp","selector",id);
        if(existing==null){rows.put(Video.obj("id",jobId,"title",title,"url","local:whatsapp","channel","","option",option,"state","done","time",System.currentTimeMillis(),"uri",uri.toString(),"summary",Video.obj("downloaded",DownloadStats.size(bytes)),"thumbnail",""));}
        else{put(existing,"state","done");put(existing,"uri",uri.toString());existing.remove("message");}
        save(ctx);
    }
    static synchronized void uri(Context ctx,String id,Uri uri) {
        JSONObject j=get(id); if (uri==null) j.remove("uri"); else put(j,"uri",uri.toString()); save(ctx);
    }
    static synchronized boolean hasQueued(){for(int i=0;i<rows.length();i++)if("queued".equals(rows.optJSONObject(i).optString("state")))return true;return false;}
    static synchronized void progress(String id,int pct,String text,String speed,String downloaded,String eta) {
        if(get(id)==null||!"active".equals(get(id).optString("state")))return;
        try{
            JSONObject prior=progress.get(id);
            boolean downloading=text.startsWith("Downloading");
            if(prior!=null){
                if(speed.isEmpty())speed=prior.optString("speed");
                if(downloaded.isEmpty())downloaded=prior.optString("downloaded");
            }
            if(!downloading)eta="Processing";
            progress.put(id,Video.obj("percent",pct,"phase",text,"speed",speed,"downloaded",downloaded,"eta",eta));
        }catch(JSONException ignored){}
    }
    static synchronized String snapshot() throws JSONException {
        JSONArray copy=new JSONArray(rows.toString());
        for(int i=0;i<copy.length();i++){JSONObject j=copy.getJSONObject(i);JSONObject live=progress.get(j.optString("id"));if(live!=null)j.put("progress",live);}
        return Video.obj("jobs",copy).toString();
    }
}
