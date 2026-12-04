package app.linkdrop;
import java.io.*;
import java.nio.file.Files;
public class MusicFinalizeTest {
    static void yes(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        File dir=Files.createTempDirectory("music-finalize").toFile();
        File source=new File(dir,"source.m4a"),converted=new File(dir,"converted.mp3"),cover=new File(dir,"cover.jpg");
        try{
            Files.write(source.toPath(),new byte[]{1});Files.write(converted.toPath(),new byte[]{2});Files.write(cover.toPath(),new byte[]{3});
            MusicFinalize.Check check=()->{};
            MusicFinalize.Result result=MusicFinalize.finish(source,true,f->converted,check);
            yes(result.file.equals(converted)&&!result.fallback);
            result=MusicFinalize.finish(source,true,f->{throw new IOException();},check);yes(result.file.equals(source)&&result.fallback);
            result=MusicFinalize.tag(converted,cover,(f,c)->{if(c!=null)throw new IOException();return f;},check);
            yes(result.file.equals(converted)&&result.coverMissing&&!result.fallback);
            result=MusicFinalize.tag(converted,cover,(f,c)->{throw new IOException();},check);
            yes(result.file.equals(converted)&&result.coverMissing&&result.fallback&&source.exists());
            result=MusicFinalize.tag(source,null,(f,c)->f,check);yes(result.coverMissing&&!result.fallback);
            try{MusicFinalize.tag(source,cover,(f,c)->{throw new InterruptedException();},check);throw new AssertionError("Cancellation swallowed");}catch(InterruptedException expected){}
            try{MusicFinalize.finish(source,true,f->{throw new IOException();},()->{throw new InterruptedException();});throw new AssertionError("Cancellation swallowed");}catch(InterruptedException expected){}
            System.out.println("MusicFinalize: fallback and cancellation tests passed");
        }finally{for(File f:dir.listFiles())f.delete();dir.delete();}
    }
}
