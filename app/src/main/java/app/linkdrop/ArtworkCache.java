package app.linkdrop;

import android.content.Context;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

final class ArtworkCache {
    private static final long TTL=24L*60*60*1000, MAX_BYTES=30L*1024*1024;
    // Serialize only requests for the same cache bucket, not every image request.
    private static final Object[] LOCKS=new Object[16];
    static {for(int i=0;i<LOCKS.length;i++)LOCKS[i]=new Object();}
    private static String key(String url)throws Exception{
        byte[] bytes=MessageDigest.getInstance("SHA-256").digest(url.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder b=new StringBuilder();for(byte n:bytes)b.append(String.format(Locale.ROOT,"%02x",n&255));return b.toString();
    }
    private static void trim(File root,File keep){
        File[] files=root.listFiles(f->f.isFile()&&f.getName().endsWith(".img"));if(files==null)return;
        Arrays.sort(files,Comparator.comparingLong(File::lastModified));
        long total=0;for(File file:files)total+=file.length();
        long now=System.currentTimeMillis();
        for(File file:files){if(!file.equals(keep)&&(total>MAX_BYTES||now-file.lastModified()>TTL)){long n=file.length();if(file.delete())total-=n;}}
    }
    static File fetch(Context ctx,String url,Engine.Task task)throws Exception{
        if(!Music.artworkUrl(url))return null;
        String key=key(url);File root=new File(ctx.getCacheDir(),"covers");if(!root.mkdirs()&&!root.isDirectory())return null;
        File cached=new File(root,key+".img");
        synchronized(LOCKS[(key.hashCode()&Integer.MAX_VALUE)%LOCKS.length]){
            task.check();
            if(cached.isFile()&&cached.length()>0&&System.currentTimeMillis()-cached.lastModified()<TTL)return cached;
            File work=Files.createTempDirectory(root.toPath(),"image-").toFile();
            try{File raw=Music.downloadArtwork(url,work,task);if(raw==null)return null;
                Files.move(raw.toPath(),cached.toPath(),StandardCopyOption.REPLACE_EXISTING);
                trim(root,cached);return cached;
            }finally{Engine.remove(work);}
        }
    }
    static File copyForJob(Context ctx,String url,File folder,Engine.Task task)throws Exception{
        File cached=fetch(ctx,url,task);if(cached==null)return null;task.check();
        File target=new File(folder,"cover.img");
        try{Files.copy(cached.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING);return target;}catch(FileNotFoundException|NoSuchFileException ex){return Music.downloadArtwork(url,folder,task);}
    }
}
