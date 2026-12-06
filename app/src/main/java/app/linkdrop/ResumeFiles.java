package app.linkdrop;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Retain only single-format yt-dlp HTTP partials; never reuse completed or converted output. */
final class ResumeFiles {
    private static final long TTL=48L*60*60*1000;
    static boolean eligible(String source,String selector,String mode){
        return source!=null&&source.matches("https://www\\.youtube\\.com/watch\\?v=[A-Za-z0-9_-]{11}")&&selector!=null&&selector.matches("[0-9]{1,6}")&&("audio".equals(mode)||"video".equals(mode));
    }
    private static boolean partial(File f){return f.isFile()&&f.getName().matches("media\\.[A-Za-z0-9]{1,8}\\.part")&&f.length()>0;}
    private static void remove(File f){if(f.isDirectory()){File[] c=f.listFiles();if(c!=null)for(File child:c)remove(child);}f.delete();}
    private static File marker(File folder){return new File(folder,"resume.identity");}
    static boolean retain(File folder){
        File mark=marker(folder);long age=System.currentTimeMillis()-mark.lastModified();
        if(!mark.isFile()||mark.length()>400||age<0||age>TTL)return false;
        File[] files=folder.listFiles();if(files==null)return false;
        int count=0;for(File f:files){if(partial(f))count++;else if(f.getName().endsWith(".aria2")||f.getName().endsWith(".ytdl")||f.getName().contains("-Frag"))return false;}
        if(count!=1)return false;
        for(File f:files)if(!f.equals(mark)&&!partial(f))remove(f);
        return true;
    }
    static boolean prepare(File folder,String source,String selector)throws java.io.IOException{
        File mark=marker(folder);String identity=source+"\n"+selector;
        boolean resume=retain(folder)&&identity.equals(new String(Files.readAllBytes(mark.toPath()),StandardCharsets.UTF_8));
        if(!resume){File[] files=folder.listFiles();if(files!=null)for(File f:files)if(partial(f)||f.getName().endsWith(".ytdl")||f.getName().contains("-Frag")||f.equals(mark))remove(f);}
        Files.write(mark.toPath(),identity.getBytes(StandardCharsets.UTF_8));return resume;
    }
    private ResumeFiles(){}
}
