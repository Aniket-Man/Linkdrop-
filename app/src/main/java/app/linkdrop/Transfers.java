package app.linkdrop;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import org.json.*;
import java.io.File;
import java.util.*;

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
            if ("active".equals(state)||"queued".equals(state)||"canceling".equals(state)||"pausing".equals(state)) {
                boolean completed=false;
                String raw=j.optString("uri","");
                if (!raw.isEmpty()) {
                    Uri uri=Uri.parse(raw);
                    try (Cursor c=ctx.getContentResolver().query(uri,new String[]{MediaStore.Downloads.IS_PENDING},null,null,null)) {
                        completed=c!=null&&c.moveToFirst()&&c.getInt(0)==0;
                        if (!completed) ctx.getContentResolver().delete(uri,null,null);
                    } catch (RuntimeException ignored) { }
                }
                boolean direct=DirectDownload.isJob(j);
                String recovered=completed?"done":"canceling".equals(state)?"canceled":"pausing".equals(state)?"paused":"queued";
                put(j,"state",recovered);
                if(direct && "active".equals(state) && "queued".equals(recovered) && readyAt(j)==0)
                    put(j,"retryAt",System.currentTimeMillis());
                put(j,"message",completed?"":"canceled".equals(recovered)?"Download canceled.":"paused".equals(recovered)
                    ?"Download paused.":"Queued after interruption; download will "+(direct?"continue if supported.":"restart."));
                if (!completed) j.remove("uri");
            }
        }
        File jobs=new File(ctx.getCacheDir(),"jobs");File[] dirs=jobs.listFiles();
        if(dirs!=null)for(File dir:dirs){
            JSONObject j=get(dir.getName());String state=j==null?"":j.optString("state");
            if(!("queued".equals(state)||("failed".equals(state)&&j.optString("message").contains("(LD-NETWORK)")))||!ResumeFiles.retain(dir))Engine.remove(dir);
        }
        File[] directDirs=DirectDownload.directory(ctx,"").listFiles();
        if(directDirs!=null)for(File dir:directDirs){
            JSONObject j=get(dir.getName());
            String state=j==null?"":j.optString("state");
            boolean canRetry="queued".equals(state)||"paused".equals(state)||"failed".equals(state)&&j.optString("message").contains("(LD-NETWORK)");
            if(!DirectDownload.isJob(j)||!canRetry||!DirectDownload.hasPartial(dir))Engine.remove(dir);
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
            return fd!=null&&(DirectDownload.isJob(row)?fd.getStatSize()>=0:fd.getStatSize()>0);
        }catch(Exception ex){return false;}
    }
    private static List<String> duplicateKey(JSONObject row){
        JSONObject option=row.optJSONObject("option");
        if(option==null)return null;
        JSONObject track=option.optJSONObject("track");
        String source=track==null?row.optString("url"):track.optString("trackUrl",row.optString("url"));
        if(source.isEmpty())return null;
        if(DirectDownload.isJob(row))return Arrays.asList("direct",source,option.optString("sha256"));
        return Arrays.asList(option.optString("mode"),source,row.optString("title"),option.optString("quality"),
            option.optString("selector"),option.optString("label"),option.optString("extras"),option.optString("caption"));
    }
    private static boolean existing(Context ctx,JSONObject row){
        if(row==null)return false;
        switch(row.optString("state")){
            case "active": case "queued": case "canceling": case "paused": case "pausing":return true;
            case "done":return readable(ctx,row)&&(DirectDownload.isJob(row)||!row.optString("message").contains("Requested conversion unavailable"));
            default:return false;
        }
    }
    private static JSONObject duplicate(Context ctx,JSONObject candidate){
        List<String> key=duplicateKey(candidate);
        if(key==null)return null;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row!=null&&key.equals(duplicateKey(row))&&existing(ctx,row))return row;
        }
        return null;
    }
    private static int addPrepared(Context ctx,List<JSONObject> prepared)throws JSONException{
        Map<List<String>,List<JSONObject>> existingByKey=new HashMap<>();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null)continue;
            List<String> key=duplicateKey(row);
            if(key!=null)existingByKey.computeIfAbsent(key,unused->new ArrayList<>()).add(row);
        }
        Set<List<String>> accepted=new HashSet<>();
        JSONArray updated=new JSONArray();
        for(int i=0;i<rows.length();i++)updated.put(rows.opt(i));
        int added=0;
        for(JSONObject entry:prepared){
            List<String> key=duplicateKey(entry);
            if(key!=null){
                if(!accepted.add(key))continue;
                List<JSONObject> matches=existingByKey.get(key);
                if(matches!=null&&matches.stream().anyMatch(row->existing(ctx,row)))continue;
            }
            updated.put(entry);
            added++;
        }
        if(added>0){
            if(!ctx.getSharedPreferences("downloads",0).edit().putString("rows",updated.toString()).commit())
                throw new JSONException("Could not save the download queue.");
            rows=updated;
        }
        return added;
    }
    static synchronized JSONObject add(Context ctx,JSONObject media,JSONObject option) throws JSONException {
        init(ctx);JSONObject job=newJob(media,option);JSONObject existing=duplicate(ctx,job);if(existing!=null)return existing;rows.put(job);save(ctx);return job;
    }
    static synchronized int addBatch(Context ctx,JSONObject media,java.util.List<JSONObject> options)throws JSONException {
        init(ctx);
        // Validate the whole batch before mutating the queue, then persist once.
        java.util.ArrayList<JSONObject> prepared=new java.util.ArrayList<>();
        for(JSONObject option:options)prepared.add(newJob(media,option));
        return addPrepared(ctx,prepared);
    }
    static synchronized int addDirectBatch(Context ctx,java.util.List<java.net.URI> urls,boolean wifi,long when)throws JSONException {
        init(ctx);
        java.util.ArrayList<JSONObject> entries=new java.util.ArrayList<>();
        JSONObject option=Video.obj("mode","direct","label","Original file","sha256","","wifi",wifi,"notBefore",when);
        for(java.net.URI uri:urls){
            JSONObject media=Video.obj("url",uri.toASCIIString(),"title",DirectDownload.name(uri),"channel",uri.getHost());
            entries.add(newJob(media,option));
        }
        return addPrepared(ctx,entries);
    }
    static synchronized JSONObject get(String id) {
        for (int i=0;i<rows.length();i++) {JSONObject j=rows.optJSONObject(i); if(j.optString("id").equals(id)) return j;}
        return null;
    }
    static synchronized void failQueuedForRateLimit(Context ctx){
        boolean changed=false;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row!=null&&!DirectDownload.isJob(row)&&"queued".equals(row.optString("state"))){
                put(row,"state","failed");put(row,"message","YouTube returned a rate limit. Not attempted. Retry this download later. (LD-RATE)");changed=true;
            }
        }
        if(changed)save(ctx);
    }
    private static long readyAt(JSONObject job){
        return Math.max(DirectDownload.scheduled(job),job.optLong("retryAt"));
    }

    static synchronized JSONObject claim(Context ctx,Set<String> excluded,boolean wifi) {
        JSONObject next=null;
        long now=System.currentTimeMillis();
        for(int i=0;i<rows.length();i++){
            JSONObject job=rows.optJSONObject(i);
            if(job==null||!"queued".equals(job.optString("state"))||excluded.contains(job.optString("id")))continue;
            if(readyAt(job)>now||DirectDownload.wifiOnly(job)&&!wifi)continue;
            if(next==null)next=job;
            if(job.optBoolean("priority")){next=job;break;}
        }
        if(next==null)return null;
        String id=next.optString("id");
        put(next,"state","active");
        next.remove("message");next.remove("summary");progress.remove(id);
        save(ctx);progress(id,-1,"Preparing","","","");
        return next;
    }
    static synchronized JSONObject claimScheduled(Context ctx,boolean wifi){
        long now=System.currentTimeMillis();
        JSONObject next=null;
        for(int i=0;i<rows.length();i++){
            JSONObject job=rows.optJSONObject(i);
            if(!DirectDownload.isJob(job)||!"queued".equals(job.optString("state"))||
                    DirectDownload.wifiOnly(job)!=wifi||readyAt(job)>now)continue;
            if(next==null)next=job;
            if(job.optBoolean("priority")){next=job;break;}
        }
        if(next!=null){put(next,"state","active");next.remove("message");save(ctx);}
        return next;
    }
    static synchronized long directWakeTime(boolean wifi){
        long earliest=Long.MAX_VALUE;
        if(rows==null)return earliest;
        for(int index=0;index<rows.length();index++){
            JSONObject job=rows.optJSONObject(index);
            if(DirectDownload.isJob(job)&&"queued".equals(job.optString("state"))&&DirectDownload.wifiOnly(job)==wifi)
                earliest=Math.min(earliest,readyAt(job));
        }
        return earliest;
    }
    static synchronized boolean prioritizeDirect(Context ctx,String id,boolean priority){
        JSONObject job=get(id);
        if(!DirectDownload.isJob(job)||!"queued".equals(job.optString("state")))return false;
        put(job,"priority",priority);save(ctx);
        return true;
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
        j.remove("retryAt");j.remove("networkRetries");
        put(j,"state","queued"); j.remove("message");j.remove("assets");j.remove("summary");j.remove("matchSuggestions"); save(ctx); return true;
    }
    static synchronized boolean resumeDirect(Context ctx,String id){
        JSONObject job=get(id);
        if(!DirectDownload.isJob(job)||!"paused".equals(job.optString("state")))return false;
        ctx.getSystemService(android.app.NotificationManager.class).cancel(id,53);
        state(ctx,id,"queued","");
        return true;
    }
    static synchronized void title(Context ctx,String id,String title){
        JSONObject job=get(id);
        if(job!=null){put(job,"title",title);save(ctx);}
    }
    static synchronized void state(Context ctx,String id,String state,String message) {
        JSONObject j=get(id); if (j==null) return;
        // Both direct workers preserve partial data on network errors. Persist the
        // deadline with the queue so neither worker can immediately reclaim it.
        if("active".equals(j.optString("state")) && DirectDownload.isJob(j)){
            if("failed".equals(state) && message!=null && message.contains("(LD-NETWORK)")
                    && !message.contains("(LD-RATE)")){
                int retries=j.optInt("networkRetries");
                if(retries>=0 && retries<3){
                    long delay=15000L << (2*retries);
                    put(j,"networkRetries",retries+1);
                    put(j,"retryAt",System.currentTimeMillis()+delay);
                    state="queued";
                    message="Connection interrupted. Retry "+(retries+1)+"/3 in "+(delay/1000)+" seconds or when connected.";
                }
            }
            // An immediate file has no scheduled wake-up after service shutdown.
            if("queued".equals(state) && readyAt(j)==0)put(j,"retryAt",System.currentTimeMillis());
        }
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
        for(int i=0;i<copy.length();i++){JSONObject j=copy.getJSONObject(i);JSONObject live=progress.get(j.optString("id"));if(live!=null)j.put("progress",live);if(DirectDownload.isJob(j))j.remove("url");}
        return Video.obj("jobs",copy).toString();
    }
}
