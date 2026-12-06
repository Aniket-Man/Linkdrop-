package app.linkdrop;
import java.io.*;
import java.nio.file.Files;
public final class ResumeFilesTest{
    public static void main(String[] args)throws Exception{
        File dir=Files.createTempDirectory("linkdrop-resume").toFile();
        String url="https://www.youtube.com/watch?v=abcdefghijk";
        if(!ResumeFiles.eligible(url,"140","audio")||ResumeFiles.eligible(url,"bestaudio","music")||ResumeFiles.eligible(url,"137+140","video"))throw new AssertionError();
        if(ResumeFiles.prepare(dir,url,"140"))throw new AssertionError("new transfer");
        File part=new File(dir,"media.m4a.part");Files.write(part.toPath(),new byte[]{1,2,3});
        File old=new File(dir,"media.m4a");Files.write(old.toPath(),new byte[]{4});
        if(!ResumeFiles.retain(dir)||old.exists()||!ResumeFiles.prepare(dir,url,"140"))throw new AssertionError("resume");
        if(ResumeFiles.prepare(dir,url,"141")||part.exists())throw new AssertionError("changed selector");
        Files.write(part.toPath(),new byte[]{1});
        Files.write(new File(dir,"media.m4a.ytdl").toPath(),new byte[]{1});
        if(ResumeFiles.retain(dir))throw new AssertionError("fragment state not verified");
        System.out.println("Resume safety checks passed");
    }
}
