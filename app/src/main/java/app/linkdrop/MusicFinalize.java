package app.linkdrop;
import java.io.File;
import java.io.IOException;

/** Metadata failures cannot invalidate an intact audio file; cancellation still propagates. */
final class MusicFinalize {
    interface Check {void check()throws Exception;}
    interface Convert {File run(File source)throws Exception;}
    interface Tag {File run(File source,File cover)throws Exception;}
    static final class Result {
        final File file;final boolean fallback,coverMissing;
        Result(File f,boolean fallback,boolean coverMissing){this.file=f;this.fallback=fallback;this.coverMissing=coverMissing;}
    }
    private static File verified(File f)throws IOException{
        if(f==null||!f.isFile()||f.length()==0)throw new IOException("Missing audio");
        return f;
    }
    static Result finish(File source,boolean convert,Convert operation,Check check)throws Exception{
        check.check();verified(source);
        if(!convert)return new Result(source,false,false);
        try{File result=verified(operation.run(source));check.check();return new Result(result,false,false);}
        catch(Exception e){check.check();if(e instanceof InterruptedException)throw e;return new Result(verified(source),true,false);}
    }
    static Result tag(File source,File cover,Tag operation,Check check)throws Exception{
        check.check();verified(source);
        if(cover!=null)try{
            File result=verified(operation.run(source,cover));check.check();return new Result(result,false,false);
        }catch(Exception e){check.check();if(e instanceof InterruptedException)throw e;}
        try{File result=verified(operation.run(source,null));check.check();return new Result(result,false,true);}
        catch(Exception e){check.check();if(e instanceof InterruptedException)throw e;return new Result(verified(source),true,true);}
    }
    private MusicFinalize(){}
}
