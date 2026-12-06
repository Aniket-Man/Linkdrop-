package app.linkdrop;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class LyricsRepair {
    private static final String DIR="Download/Linkdrop/";
    private static String readSidecar(Context ctx,String name)throws Exception{
        Uri root=MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        try(Cursor c=ctx.getContentResolver().query(root,new String[]{"_id"},MediaStore.Downloads.DISPLAY_NAME+"=? AND "+MediaStore.Downloads.RELATIVE_PATH+"=?",new String[]{name,DIR},null)){
            if(c==null||!c.moveToFirst())return "";
            long id=c.getLong(0);if(c.moveToNext())throw new IOException("Multiple matching lyrics files; repair stopped");
            try(InputStream in=ctx.getContentResolver().openInputStream(ContentUris.withAppendedId(root,id));ByteArrayOutputStream out=new ByteArrayOutputStream()){
                if(in==null)return "";byte[] b=new byte[4096];int n;
                while((n=in.read(b))!=-1){if(out.size()+n>300000)throw new IOException("Lyrics file too large");out.write(b,0,n);}
                return out.toString("UTF-8").replaceFirst("^\\uFEFF","").trim();
            }
        }
    }
    static void repair(Context ctx,String id)throws Exception{repair(ctx,id,false);}
    static void repair(Context ctx,String id,boolean full)throws Exception{
        JSONObject job=Transfers.get(id);
        if(job==null||!"done".equals(job.optString("state"))||!"music".equals(job.getJSONObject("option").optString("mode")))throw new IOException("Select a completed music download");
        Uri original=Uri.parse(job.optString("uri"));String name;
        try(Cursor c=ctx.getContentResolver().query(original,new String[]{MediaStore.Downloads.DISPLAY_NAME,MediaStore.Downloads.RELATIVE_PATH},null,null,null)){
            if(c==null||!c.moveToFirst()||!DIR.equals(c.getString(1)))throw new IOException("Original audio not found in LinkDrop downloads");
            name=c.getString(0);
        }
        int dot=name.lastIndexOf('.');if(dot<1)throw new IOException("Unsupported audio file");
        String stem=name.substring(0,dot),ext=name.substring(dot+1).toLowerCase(Locale.ROOT);
        if(!ext.matches("flac|mp3|m4a|mp4|opus|ogg"))throw new IOException("This audio format cannot be repaired directly");
        String plain=readSidecar(ctx,stem+".txt"),synced=readSidecar(ctx,stem+".lrc");
        if(plain.isEmpty()&&!synced.isEmpty())plain=Lyrics.plainFromLrc(synced);
        if(plain.isEmpty()&&!full)throw new IOException("No saved lyrics found beside this audio file");
        File folder=new File(ctx.getCacheDir(),"repair-"+java.util.UUID.randomUUID());
        if(!folder.mkdir())throw new IOException("Could not prepare repair");
        Uri pending=null;
        try{
            File source=new File(folder,"original."+ext);
            try(InputStream in=ctx.getContentResolver().openInputStream(original);OutputStream out=new FileOutputStream(source)){
                if(in==null)throw new IOException("Could not open original audio");Engine.copy(in,out);
            }
            JSONObject tags=new JSONObject();tags.put("lyrics",plain);if(!synced.isEmpty())tags.put("syncedLyrics",synced);
            Engine.Task task=new Engine.Task();File repaired;
            if(full){
                JSONObject track=job.getJSONObject("option").optJSONObject("track");if(track==null)throw new IOException("Missing original track details");
                track=new JSONObject(track.toString());
                if(plain.isEmpty()){
                    JSONObject found=Lyrics.lookup(ctx,task,source,track,true);
                    if(found!=null){plain=found.optString("plain");synced=found.optString("synced");}
                }
                if(!plain.isEmpty())track.put("lyrics",plain);
                if(!synced.isEmpty())track.put("syncedLyrics",synced);
                File cover=null;try{cover=Music.cover(ctx,track,folder,task,url->{});if(cover!=null)cover=Engine.normalizeCover(cover);}catch(Exception ex){task.check();}
                repaired=Engine.tagMusic(ctx,task,source,cover,track);
            }else repaired=Engine.embedLyrics(ctx,task,source,tags);
            ContentValues v=new ContentValues();v.put(MediaStore.Downloads.DISPLAY_NAME,stem+(full?" (metadata repaired).":" (lyrics repaired).")+ext);
            String mime=ctx.getContentResolver().getType(original);v.put(MediaStore.Downloads.MIME_TYPE,mime==null?"audio/"+ext:mime);
            v.put(MediaStore.Downloads.RELATIVE_PATH,DIR);v.put(MediaStore.Downloads.IS_PENDING,1);
            pending=ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,v);if(pending==null)throw new IOException("Could not create repaired copy");
            try(InputStream in=new FileInputStream(repaired);OutputStream out=ctx.getContentResolver().openOutputStream(pending)){
                if(out==null)throw new IOException("Could not save repaired copy");Engine.copy(in,out);
            }
            v.clear();v.put(MediaStore.Downloads.IS_PENDING,0);
            if(ctx.getContentResolver().update(pending,v,null,null)!=1)throw new IOException("Could not publish repaired copy");
            JSONObject report=job.optJSONObject("assets");report=report==null?new JSONObject():new JSONObject(report.toString());if(!full){report.put("embeddedLyrics","verified");report.remove("embedError");}else report.put("metadataRepair","Copy saved; review tags and artwork.");
            report.put("repair","Repaired copy saved; original audio and separate lyrics retained.");
            Transfers.repaired(ctx,id,pending,report);pending=null;
        }finally{if(pending!=null)try{ctx.getContentResolver().delete(pending,null,null);}catch(Exception ignored){}Engine.remove(folder);}
    }
}
