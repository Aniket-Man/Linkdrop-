package app.linkdrop;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.MediaStore;
import java.io.*;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

final class DirectDownload {
    private static final Pattern LINK = Pattern.compile("(?i)https?://[^\\s<>\"\\p{Cntrl}]+");

    static URI sharedLink(String text) {
        if (text == null || text.length() > 16384) return null;
        URI full = link(text.trim());
        if (full != null) return full;
        Matcher urls = LINK.matcher(text);
        if (!urls.find()) return null;
        String candidate = urls.group();
        return urls.find() ? null : link(candidate);
    }

    static URI link(String text) {
        URI uri = DirectFilePolicy.parse(text);
        if (uri == null) return null;
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        for (String platform : new String[]{"youtube.com", "youtu.be", "spotify.com", "instagram.com", "x.com", "twitter.com"}) {
            if (host.equals(platform) || host.endsWith("." + platform)) return null;
        }
        return uri;
    }

    static String name(URI uri) {
        String path = uri.getPath();
        if (path == null || path.isEmpty() || path.endsWith("/")) return "Download from " + uri.getHost();
        return DirectFilePolicy.filename(path.substring(path.lastIndexOf('/') + 1));
    }

    static boolean isJob(JSONObject job) {
        JSONObject option = job == null ? null : job.optJSONObject("option");
        return option != null && "direct".equals(option.optString("mode"));
    }

    static boolean wifiOnly(JSONObject job){return isJob(job)&&job.optJSONObject("option").optBoolean("wifi");}
    static long scheduled(JSONObject job){return isJob(job)?Math.max(0,job.optJSONObject("option").optLong("notBefore")):0;}

    static File directory(Context context, String id) {
        return new File(new File(context.getNoBackupFilesDir(), "direct-jobs"), id);
    }

    static boolean hasPartial(File folder) {
        File data=new File(folder,"data.part");
        return data.isFile()&&(new File(folder,"complete.json").isFile()
            ||data.length()>0&&new File(folder,"identity.json").isFile())
            ||new File(folder,"aria.part").length()>0&&new File(folder,"aria.part.aria2").length()>0
                &&new File(folder,"aria.identity.json").isFile();
    }

    static String save(Context ctx,JSONObject job,Engine.Task task,File file,JSONObject result,DownloadStats stats)throws Exception{
        String id=job.getString("id"),title=job.optString("title");
        String name=DirectFilePolicy.filename(result.optString("name"));
        if(name.equals("download")&&!title.startsWith("Download from "))name=title;
        ContentValues values=new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME,name);
        values.put(MediaStore.Downloads.MIME_TYPE,result.optString("mime","application/octet-stream"));
        values.put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/Linkdrop");
        values.put(MediaStore.Downloads.IS_PENDING,1);
        Uri pending=ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
        if(pending==null)throw new IOException("Could not create the file in Downloads.");
        boolean saved=false;
        try{
            Transfers.uri(ctx,id,pending);
            try(InputStream input=new FileInputStream(file);OutputStream output=ctx.getContentResolver().openOutputStream(pending)){
                if(output==null)throw new IOException("Could not write to Downloads.");
                byte[] buffer=new byte[131072];
                for(int count;(count=input.read(buffer))!=-1;){task.check();output.write(buffer,0,count);}
            }
            try(android.os.ParcelFileDescriptor fd=ctx.getContentResolver().openFileDescriptor(pending,"r")){
                if(fd==null||fd.getStatSize()>=0&&fd.getStatSize()!=file.length())
                    throw new IOException("Saved file size mismatch. Check storage and retry.");
            }
            synchronized(Transfers.class){
                task.check();
                if(!"active".equals(job.optString("state")))throw new InterruptedException();
                values.clear();
                values.put(MediaStore.Downloads.IS_PENDING,0);
                if(ctx.getContentResolver().update(pending,values,null,null)!=1)throw new IOException("Could not publish the file.");
                saved=true;
                Transfers.title(ctx,id,name);
                Transfers.summary(ctx,id,Video.obj("speed",stats.average(),"downloaded",DownloadStats.size(file.length()),
                    "eta",stats.elapsed(SystemClock.elapsedRealtime())));
                Transfers.state(ctx,id,"done","");
            }
        }finally{
            if(!saved){
                try{ctx.getContentResolver().delete(pending,null,null);}catch(RuntimeException ignored){}
                Transfers.uri(ctx,id,null);
            }
        }
        return name;
    }

    static String failure(String code) {
        switch (code) {
            case "address": return "This download must use a public HTTP or HTTPS address.";
            case "redirect": return "The download redirected to an unsupported address.";
            case "page": return "This link opens a webpage. Paste the direct file link.";
            case "response": return "The server returned an unsupported download response.";
            case "wifi": return "Waiting for Wi-Fi. (LD-WIFI)";
            case "representation": return "The server changed the file during the download. Retry to fetch the new version.";
            case "rate": return "The file server is limiting requests. Retry later. (LD-RATE)";
            case "access": return "The file server denied access to this download.";
            case "size": return "This file is larger than the transfer engine can represent.";
            case "storage": return "There is not enough free space to download and save this file.";
            case "checksum": return "The file did not match the expected SHA-256.";
            case "native_tls": return "Direct aria2 TLS transfer failed. Retry with the verified gateway if appropriate.";
            case "tls": return "The file server’s TLS certificate could not be verified.";
            case "network": return "The file download was interrupted. Retry to continue when supported. (LD-NETWORK)";
            default: return "The file server did not return a downloadable file.";
        }
    }

    private DirectDownload() {}
}
