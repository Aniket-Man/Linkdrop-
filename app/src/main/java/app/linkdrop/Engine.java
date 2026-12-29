package app.linkdrop;

import android.content.Context;
import org.json.JSONObject;
import org.json.JSONArray;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;

final class Engine {
    interface Line { void read(String line); }

    static class Task {
        private final java.util.Set<Process> processes=new java.util.HashSet<>();
        private final java.util.Set<Task> children=new java.util.HashSet<>();
        private boolean canceled;
        private Thread runner;
        synchronized void bindRunner(){runner=Thread.currentThread();if(canceled)runner.interrupt();}
        synchronized void unbindRunner(){runner=null;}
        synchronized void attach(Process p) throws InterruptedException {
            if(canceled){p.destroyForcibly();throw new InterruptedException();}
            processes.add(p);
        }
        synchronized void detach(Process p){processes.remove(p);}
        synchronized Task child() throws InterruptedException {check();Task t=new Task();children.add(t);return t;}
        synchronized void releaseChild(Task t){children.remove(t);}
        synchronized void cancel(){
            canceled=true;
            for(Task child:children)child.cancel();
            for(Process p:processes)try{p.destroyForcibly();}catch(RuntimeException ignored){}
            if(runner!=null)runner.interrupt();
        }
        synchronized void check() throws InterruptedException { if(canceled||Thread.currentThread().isInterrupted())throw new InterruptedException(); }
    }

    private static final String VERSION = "engine-2026.12.06-r3";
    static String text(InputStream input) throws IOException {
        try (InputStream in = input; ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            copy(in,bytes); return bytes.toString("UTF-8");
        }
    }
    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[65536]; int n;
        while ((n=in.read(buffer)) != -1) out.write(buffer,0,n);
    }
    static void remove(File f) {
        if (f.isDirectory() && !Files.isSymbolicLink(f.toPath())) {
            File[] contents = f.listFiles();
            if (contents!=null) for (File child:contents) remove(child);
        }
        f.delete();
    }
    private static synchronized File setup(Context ctx) throws Exception {
        File home = new File(ctx.getNoBackupFilesDir(),VERSION);
        File nativeDir = new File(ctx.getApplicationInfo().nativeLibraryDir);
        for (String name : Arrays.asList("libpython.so", "libqjs.so", "libffmpeg.so", "libffprobe.so")) {
            if (!new File(nativeDir,name).canExecute()) throw new IOException("A required local runtime is missing or not executable. (LD-RUNTIME)");
        }
        if (new File(home,"ready").isFile() && new File(home,"yt-dlp.pyz").length()>0
                && new File(home,"python/usr/lib").isDirectory() && new File(home,"bin/ffmpeg").canExecute()
                && new File(home,"bin/ffprobe").canExecute()) return home;
        remove(home);
        if (!home.mkdirs()) throw new IOException("Could not prepare the download engine.");
        for (String name : Arrays.asList("python","ffmpeg")) {
            String archive = "lib"+name+".zip.so";
            JSONObject links = new JSONObject(text(ctx.getAssets().open(archive+".links")));
            File root = new File(home,name);
            String prefix = root.getCanonicalPath()+File.separator;
            try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(new FileInputStream(new File(nativeDir,archive))))) {
                ZipEntry e;
                while ((e=zip.getNextEntry())!=null) {
                    File dest = new File(root,e.getName());
                    if (!dest.getCanonicalPath().startsWith(prefix)) throw new IOException("Invalid runtime path.");
                    if (links.has(e.getName())) continue;
                    if (e.isDirectory()) { dest.mkdirs(); continue; }
                    dest.getParentFile().mkdirs();
                    try (OutputStream out = new BufferedOutputStream(new FileOutputStream(dest))) { copy(zip,out); }
                }
            }
            for (Iterator<String> it=links.keys();it.hasNext();) {
                String entry = it.next();
                File link = new File(root,entry);
                String target = links.getString(entry);
                if (new File(target).isAbsolute() || !new File(link.getParentFile(),target).getCanonicalPath().startsWith(prefix))
                    throw new IOException("Invalid runtime link.");
                Files.createSymbolicLink(link.toPath(),new File(target).toPath());
            }
        }
        try (InputStream in = ctx.getAssets().open("yt-dlp.pyz");
             OutputStream out = new FileOutputStream(new File(home,"yt-dlp.pyz"))) { copy(in,out); }
        File bin = new File(home,"bin");
        if (!bin.mkdir()) throw new IOException("Could not prepare media tools.");
        for (String name:Arrays.asList("ffmpeg","ffprobe"))
            Files.createSymbolicLink(new File(bin,name).toPath(),new File(nativeDir,"lib"+name+".so").toPath());
        if (!new File(home,"ready").createNewFile()) throw new IOException("Could not finish engine setup.");
        return home;
    }

    // Private, bounded, in-memory cache. Signed URLs are never persisted in download history.
    private static final LinkedHashMap<String,Info> infos=new LinkedHashMap<>(4,0.75f,true);
    private static final class Info {
        final long time=android.os.SystemClock.elapsedRealtime(); final String raw;
        Info(String raw){this.raw=raw;}
    }
    static synchronized void rememberInfo(String url,String raw){
        if(raw.length()>4_000_000)return;
        infos.put(url,new Info(raw));while(infos.size()>3)infos.remove(infos.keySet().iterator().next());
    }
    static synchronized String freshInfo(String url){
        Info i=infos.get(url);if(i==null)return null;
        if(android.os.SystemClock.elapsedRealtime()-i.time>90_000){infos.remove(url);return null;}return i.raw;
    }
    static synchronized void forgetInfo(String url){infos.remove(url);}
    static void warmUp(Context ctx) throws Exception {
        File home=setup(ctx);
        try { LookupWorker.warm(ctx,home); } catch (IOException ignored) { /* CLI fallback */ }
    }
    private static final java.util.concurrent.Semaphore requests=new java.util.concurrent.Semaphore(2,true);
    private static final java.util.concurrent.Semaphore downloads=new java.util.concurrent.Semaphore(5,true);
    private static final java.util.concurrent.Semaphore audioProcessing=new java.util.concurrent.Semaphore(2,true);
    private static long lastStart;
    private static void enter(Task task,java.util.concurrent.Semaphore gate)throws Exception{
        acquire(task,gate);
        try{
            task.check();
            synchronized(Engine.class){
                long wait=750-(android.os.SystemClock.elapsedRealtime()-lastStart);
                if(wait>0)Thread.sleep(wait);
                task.check();lastStart=android.os.SystemClock.elapsedRealtime();
            }
        }catch(Exception ex){gate.release();throw ex;}
    }
    private static void acquire(Task task,java.util.concurrent.Semaphore gate)throws InterruptedException{
        while(!gate.tryAcquire(250,java.util.concurrent.TimeUnit.MILLISECONDS))task.check();
        try{task.check();}catch(InterruptedException e){gate.release();throw e;}
    }
    static String lookup(Context ctx,Task task,List<String> args)throws Exception {
        enter(task,requests);
        try{return lookupRaw(ctx,task,args);}finally{requests.release();}
    }
    private static String lookupRaw(Context ctx,Task task,List<String> args)throws Exception {
        long started=android.os.SystemClock.elapsedRealtime();
        File home=setup(ctx);
        try { return LookupWorker.request(ctx,home,task,args); }
        catch (LookupWorker.Rejected e) { throw e; }
        catch (IOException e) { task.check(); return runRaw(ctx,task,args,null); }
        finally { android.util.Log.d("LinkDropTiming","lookup ms="+(android.os.SystemClock.elapsedRealtime()-started)); }
    }
    static List<String> lookupArgs(Context ctx,File home,List<String> args) {
        String nativeDir=ctx.getApplicationInfo().nativeLibraryDir;
        List<String> result=new ArrayList<>(Arrays.asList(
              "--ignore-config","--no-playlist","--cache-dir",new File(home,"yt-dlp-cache").toString(),
              "--color","never","--socket-timeout","20","--retries","1","--fragment-retries","1",
              "--extractor-retries","0","--retry-sleep","http:2","--retry-sleep","fragment:2","--no-js-runtimes","--js-runtimes","quickjs:"+nativeDir+"/libqjs.so",
              "--ffmpeg-location",new File(home,"bin").toString()));
        result.addAll(args);return result;
    }
    static Process startLookupWorker(Context ctx,File home)throws IOException {
        String nativeDir=ctx.getApplicationInfo().nativeLibraryDir;
        String script=text(ctx.getAssets().open("lookup_worker.py"));
        ProcessBuilder pb=new ProcessBuilder(nativeDir+"/libpython.so","-u","-c",script,new File(home,"yt-dlp.pyz").toString());
        configure(ctx,home,pb);return pb.start();
    }

    static String run(Context ctx, Task task, List<String> args, Line progress) throws Exception {
        enter(task,downloads);
        try{return runRaw(ctx,task,args,progress);}finally{downloads.release();}
    }
    private static String runRaw(Context ctx, Task task, List<String> args, Line progress) throws Exception {
        task.check();
        File home = setup(ctx);
        task.check();
        String nativeDir = ctx.getApplicationInfo().nativeLibraryDir;
        List<String> command=new ArrayList<>(Arrays.asList(nativeDir+"/libpython.so",new File(home,"yt-dlp.pyz").toString()));
        command.addAll(lookupArgs(ctx,home,args));
        ProcessBuilder pb=new ProcessBuilder(command);configure(ctx,home,pb);
        Process p=pb.start();
        task.attach(p);
        StringBuilder errors = new StringBuilder();
        Thread stderr = new Thread(() -> {
            try (BufferedReader reader = reader(p.getErrorStream())) {
                String line;
                while ((line=reader.readLine())!=null) {
                    if (errors.length()>12000) errors.delete(0,6000);
                    errors.append(line).append('\n');
                }
            } catch (IOException ignored) { }
        });
        stderr.start();
        StringBuilder data = new StringBuilder();
        try (BufferedReader reader=reader(p.getInputStream())) {
            String line;
            while ((line=reader.readLine())!=null) {
                if (progress!=null) progress.read(line);
                else data.append(line).append('\n');
            }
            int exit=p.waitFor(); stderr.join(); task.check();
            if (exit!=0) throw new IOException(EngineFailure.describe(errors.toString()));
            return data.toString();
        } finally { task.detach(p); p.destroy(); }
    }
    private static synchronized File galleryHome(Context ctx,File home)throws IOException{
        File target=new File(home,"gallery-runtime-1.32.22-ytm-1.12.4-rf-3.14.3");
        if(new File(target,"gallery_dl/__main__.py").isFile()&&new File(target,"ytmusicapi/__init__.py").isFile()&&new File(target,"certifi/cacert.pem").isFile())return target;
        remove(target);target.mkdirs();String prefix=target.getCanonicalPath()+File.separator;
        try(java.util.zip.ZipInputStream z=new java.util.zip.ZipInputStream(ctx.getAssets().open("gallery-runtime.zip"))){java.util.zip.ZipEntry e;
            while((e=z.getNextEntry())!=null){File dest=new File(target,e.getName());if(!dest.getCanonicalPath().startsWith(prefix))throw new IOException("Invalid gallery runtime.");if(e.isDirectory()){dest.mkdirs();continue;}dest.getParentFile().mkdirs();try(OutputStream out=new FileOutputStream(dest)){copy(z,out);}}
        }catch(IOException e){remove(target);throw e;}return target;
    }
    static String gallery(Context ctx,Task task,String url)throws Exception{
        enter(task,requests);
        try{
            File home=setup(ctx),runtime=galleryHome(ctx,home);task.check();
            List<String> args=new ArrayList<>(Arrays.asList(ctx.getApplicationInfo().nativeLibraryDir+"/libpython.so","-m","gallery_dl","--config-ignore","--dump-json","--retries","0","-o","extractor.twitter.ratelimit=abort","-o","extractor.twitter.retries-api=0","-o","extractor.twitter.quoted=false","-o","extractor.twitter.retweets=false","--",url));
            ProcessBuilder pb=new ProcessBuilder(args);configure(ctx,home,pb);pb.environment().put("PYTHONPATH",runtime.getPath());pb.environment().put("REQUESTS_CA_BUNDLE",new File(runtime,"certifi/cacert.pem").getPath());
            Process process=pb.start();task.attach(process);
            StringBuilder err=new StringBuilder();Thread stderr=new Thread(()->{try(BufferedReader r=reader(process.getErrorStream())){String l;while((l=r.readLine())!=null){if(err.length()>16000)err.delete(0,8000);err.append(l).append('\n');}}catch(IOException ignored){}});stderr.start();
            try(BufferedReader in=reader(process.getInputStream())){StringBuilder data=new StringBuilder();String line;while((line=in.readLine())!=null){task.check();if(data.length()+line.length()>8_000_000)throw new IOException("Social metadata too large.");data.append(line).append('\n');}
                int code=process.waitFor();stderr.join();task.check();if(code!=0)throw new IOException(Social.safeError(err.toString()));return data.toString();
            }finally{task.detach(process);process.destroyForcibly();}
        }finally{requests.release();}
    }
    static JSONObject catalogue(Context ctx,Task task,String query,String kind)throws Exception{
        if(query==null||query.trim().isEmpty()||query.length()>300||!MusicCatalogue.validKind(kind))throw new IOException("Invalid music search.");
        enter(task,requests);
        try{
            File home=setup(ctx),runtime=galleryHome(ctx,home);task.check();
            String script;
            try(InputStream in=ctx.getAssets().open("music_catalogue.py")){script=text(in);}
            ProcessBuilder pb=new ProcessBuilder(ctx.getApplicationInfo().nativeLibraryDir+"/libpython.so","-u","-c",script,query,kind);
            configure(ctx,home,pb);pb.environment().put("PYTHONPATH",runtime.getPath());pb.environment().put("REQUESTS_CA_BUNDLE",new File(runtime,"certifi/cacert.pem").getPath());
            pb.environment().put("RAPIDFUZZ_IMPLEMENTATION","python");
            pb.redirectErrorStream(true);
            Process process=pb.start();
            java.util.concurrent.ScheduledExecutorService timer=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
            java.util.concurrent.ScheduledFuture<?> deadline=timer.schedule(()->process.destroyForcibly(),"playlist".equals(kind)?150:35,java.util.concurrent.TimeUnit.SECONDS);
            try{
                task.attach(process);StringBuilder raw=new StringBuilder();
                try(BufferedReader in=reader(process.getInputStream())){
                    String line;while((line=in.readLine())!=null){task.check();if(raw.length()+line.length()>24*1024*1024)throw new IOException("Music catalogue response too large.");raw.append(line).append('\n');}
                }
                int status=process.waitFor();task.check();
                if(status!=0)throw new IOException("Music catalogue unavailable. Try again. (LD-NETWORK)");
                JSONObject data=null;
                for(String line:raw.toString().split("\n"))try{JSONObject candidate=new JSONObject(line);if(candidate.has("items")||candidate.has("error"))data=candidate;}catch(org.json.JSONException ignored){}
                if(data==null)throw new IOException("Music catalogue response unavailable.");
                switch(data.optString("error")){
                    case "rate":throw new IOException("Music catalogue is temporarily rate limited. Retry later. (LD-RATE)");
                    case "access":throw new IOException("Music catalogue declined the request. (LD-ACCESS)");
                    case "network":throw new IOException("Music catalogue connection interrupted. (LD-NETWORK)");
                    case "":return data;
                    default:throw new IOException("Music catalogue unavailable. Try again.");
                }
            }finally{deadline.cancel(false);timer.shutdownNow();task.detach(process);process.destroyForcibly();}
        }finally{requests.release();}
    }
    interface DirectProgress { void update(long bytes,long total,String engine); }

    static boolean hasAria(Context ctx){
        return new File(ctx.getApplicationInfo().nativeLibraryDir,"libaria2c.so").canExecute();
    }

    static boolean supportsCronet(){
        if(android.os.Build.VERSION.SDK_INT<31)return false;
        try{
            if(android.os.Build.VERSION.SDK_INT<34&&android.os.ext.SdkExtensions.getExtensionVersion(31)<7)return false;
            Class.forName("android.net.http.HttpEngine");return true;
        }catch(ClassNotFoundException|LinkageError|RuntimeException e){return false;}
    }
    static boolean hasPreferredVideoTransport(Context ctx){
        return hasAria(ctx)||("cronet".equals(ctx.getSharedPreferences("settings",0).getString("videoTransport","gateway"))&&supportsCronet());
    }

    static boolean hasTlsAria(Context ctx){
        if(!hasAria(ctx))return false;
        try(InputStream input=ctx.getAssets().open("licenses/aria2/TLS-CANDIDATE")){return "openssl-3.5.10\nno-redirects\n".equals(text(input));}catch(IOException ex){return false;}
    }
    static JSONObject ariaMediaFormat(String raw,String selector,String ext){return MediaFormatPolicy.ariaMediaFormat(raw,selector,ext);}
    static JSONObject preferredVideoFormat(String raw,String selector,String ext){JSONObject result=MediaFormatPolicy.ariaMediaFormat(raw,selector,ext,true);if(result!=null)try{result.put("video_transport",true);}catch(Exception ignored){}return result;}
    static JSONObject[] splitMediaFormats(String raw,String selector,String ext){return MediaFormatPolicy.splitMediaFormats(raw,selector,ext);}
    static File exactStream(Context ctx,Task task,File folder,String raw,JSONObject format,int connections,boolean preferAria,int ceiling,DirectProgress progress)throws Exception{
        task.check();
        if(!folder.mkdirs()&&!folder.isDirectory())throw new IOException("Could not create stream folder.");
        String ext=format.getString("ext"),selector=format.getString("selector");long total=format.getLong("media_size");
        File file=new File(folder,"media."+ext);
        final String[] nativeLabel={"yt-dlp"};
        if(preferAria&&downloadAcceleratedMedia(ctx,task,folder,format,connections,ceiling,(bytes,expected,engine)->{if(engine.startsWith("yt-dlp"))nativeLabel[0]=engine;progress.update(bytes,expected,engine);})){
            Files.move(new File(folder,"data.part").toPath(),file.toPath());
        }else{
            progress.update(0,total,nativeLabel[0]);
            File info=new File(folder,"lookup.json");
            try{
                Files.write(info.toPath(),raw.getBytes(StandardCharsets.UTF_8));
                List<String> args=new ArrayList<>(Arrays.asList("--newline","--progress","--no-simulate","--no-warnings",
                    "--progress-template","download:LDSTREAM|%(progress.downloaded_bytes)s",
                    "--concurrent-fragments",Integer.toString(connections),"--abort-on-unavailable-fragments",
                    "-f",selector,"-o",new File(folder,"media.%(ext)s").getPath(),"--load-info-json",info.getPath()));
                run(ctx,task,args,line->{if(line.startsWith("LDSTREAM|")){long bytes=DownloadStats.number(line.substring(9));if(bytes>=0)progress.update(bytes,total,nativeLabel[0]);}});
            }finally{info.delete();}
        }
        task.check();
        if(!file.isFile()||file.length()<=0||(total>0&&file.length()!=total))throw new IOException("Selected stream length did not match its declared size.");
        return file;
    }
    static File mergeExactStreams(Context ctx,Task task,File video,File audio,File output)throws Exception{
        return audioTool(ctx,task,Arrays.asList("-i",video.getPath(),"-i",audio.getPath(),"-map","0:v:0","-map","1:a:0","-c","copy"),output);
    }

    static JSONObject downloadDirect(Context ctx,Task task,String url,File folder,String checksum,int limit,int connections,long network,DirectProgress progress)throws Exception {
        return runDirect(ctx,task,folder,connections,progress,Video.obj("url",url,"sha256",checksum,
            "bytes_per_second",limit,"network",Long.toUnsignedString(network)));
    }

    static void verifyMerge(Context ctx,Task task,File file)throws Exception {
        File home=setup(ctx);
        ProcessBuilder builder=new ProcessBuilder(new File(home,"bin/ffprobe").getPath(),
            "-v","error","-show_entries","stream=codec_type","-of","csv=p=0",file.getAbsolutePath())
            .redirectError(new File("/dev/null"));
        configure(ctx,home,builder);
        Process p=builder.start();
        try{
            task.attach(p);
            if(!p.waitFor(30,java.util.concurrent.TimeUnit.SECONDS))throw new IOException("Media verification timed out. Retry the download.");
            String tracks=text(p.getInputStream());
            if(p.exitValue()!=0||!tracks.contains("video")||!tracks.contains("audio"))
                throw new IOException("Incomplete merge. Select a different video and audio format.");
        }finally{task.detach(p);p.destroyForcibly();}
    }

    static boolean downloadAcceleratedMedia(Context ctx,Task task,File folder,JSONObject format,int connections,DirectProgress progress)throws Exception {
        return downloadAcceleratedMedia(ctx,task,folder,format,connections,connections,progress);
    }
    static boolean downloadAcceleratedMedia(Context ctx,Task task,File folder,JSONObject format,int connections,int ceiling,DirectProgress progress)throws Exception {
        if(connections<1)return false;
        JSONObject request=new JSONObject(format.toString());request.put("media",true);
        request.put("ceiling",Math.max(connections,Math.min(TurboPolicy.MAX_CONNECTIONS,ceiling)));
        String transport=ctx.getSharedPreferences("settings",0).getString("videoTransport","gateway");
        if(format.optBoolean("video_transport")&&"cronet".equals(transport)&&supportsCronet()){
            if(CronetVideo.download(ctx,task,folder,format,progress))return true;
            android.util.Log.i("LinkDropTiming","Cronet not eligible; using verified gateway");
        }
        if(!hasAria(ctx))return false;
        if(format.optBoolean("video_transport")&&"tls".equals(transport)&&hasTlsAria(ctx))request.put("direct_tls",true);
        String history=turboHistoryKey(ctx,format.optLong("media_size"));
        android.content.SharedPreferences prefs=ctx.getSharedPreferences("turbo-history-v1",0);
        long now=System.currentTimeMillis();
        long age=now-prefs.getLong(history+".time",0);
        int hint=age>=0&&age<7L*24*60*60*1000?prefs.getInt(history,0):0;
        request.put("initial_connections",Math.max(0,Math.min(connections,hint)));
        JSONObject result=runDirect(ctx,task,folder,connections,progress,request);
        if(result.optBoolean("unsupported")){
            String reason=result.optString("reason","range validation or native engine unavailable");
            android.util.Log.i("LinkDropTiming","aria2 fallback: "+reason);
            progress.update(0,format.optLong("media_size"),"yt-dlp ("+reason+")");
            return false;
        }
        int learned=result.optInt("preferred_connections",0);
        if(connections>1&&learned>=1&&learned<=connections)
            prefs.edit().putInt(history,learned).putLong(history+".time",System.currentTimeMillis()).apply();
        return true;
    }

    private static String turboHistoryKey(Context ctx,long bytes){
        String network="unknown";int bandwidth=0;
        try{
            android.net.ConnectivityManager cm=ctx.getSystemService(android.net.ConnectivityManager.class);
            android.net.Network n=cm==null?null:cm.getActiveNetwork();
            android.net.NetworkCapabilities c=n==null?null:cm.getNetworkCapabilities(n);
            if(c!=null){network=c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)?"wifi":c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)?"cellular":"other";
                network+=c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)?"-unmetered":"-metered";bandwidth=c.getLinkDownstreamBandwidthKbps();}
        }catch(RuntimeException ignored){}
        return network+"-"+(bandwidth>=50000?"fast":bandwidth>=10000?"medium":"slow")+"-"+(bytes<=0?"unknown":bytes<50*TurboPolicy.MIB?"small":bytes<TurboPolicy.GIB?"medium":"large");
    }

    private static JSONObject runDirect(Context ctx,Task task,File folder,int connections,DirectProgress progress,JSONObject request)throws Exception{
        task.check();
        File home=setup(ctx);
        String script=text(ctx.getAssets().open("direct_acceleration.py"))+"\n"
                +text(ctx.getAssets().open("direct_download.py"));
        File nativeDir=new File(ctx.getApplicationInfo().nativeLibraryDir);
        File aria=new File(nativeDir,"libaria2c.so");
        String python=new File(nativeDir,"libpython.so").getPath();
        request.put("folder",folder.getPath());
        request.put("connections",connections);
        request.put("aria",aria.canExecute()?aria.getPath():"");
        request.put("yt_dlp",new File(home,"yt-dlp.pyz").getPath());
        ProcessBuilder builder=new ProcessBuilder(python,"-u","-c",script).redirectError(new File("/dev/null"));
        configure(ctx,home,builder);
        Process process=builder.start();
        try {
            task.attach(process);
            try(OutputStream input=process.getOutputStream()){
                input.write(request.toString().getBytes(StandardCharsets.UTF_8));
            }
            JSONObject result=null;
            try(BufferedReader output=reader(process.getInputStream())){
                for(String line;(line=output.readLine())!=null;){
                    task.check();
                    JSONObject event=new JSONObject(line);
                    if(event.has("error"))throw new IOException(DirectDownload.failure(event.getString("error")));
                    if(event.optBoolean("done"))result=event;
                    else progress.update(event.getLong("bytes"),event.getLong("total"),event.optString("engine","HTTP"));
                }
            }
            int exit=process.waitFor();
            task.check();
            if(exit!=0||result==null)throw new IOException("The direct download engine stopped unexpectedly.");
            return result;
        } finally {
            task.detach(process);
            process.destroyForcibly();
            boolean interrupted=Thread.interrupted();
            try{process.waitFor(2,java.util.concurrent.TimeUnit.SECONDS);}
            catch(InterruptedException ex){interrupted=true;}
            if(interrupted)Thread.currentThread().interrupt();
        }
    }

    private static void configure(Context ctx,File home,ProcessBuilder pb) {
        String nativeDir=ctx.getApplicationInfo().nativeLibraryDir;
        File py=new File(home,"python/usr");
        Map<String,String> env=pb.environment();
        env.put("LD_LIBRARY_PATH",nativeDir+":"+py+"/lib:"+new File(home,"ffmpeg/usr/lib"));
        env.put("PATH",nativeDir+":"+new File(home,"bin")+":/system/bin");
        env.put("SSL_CERT_FILE",py+"/etc/tls/cert.pem");
        env.put("PYTHONHOME",py.toString());
        env.put("PYTHONDONTWRITEBYTECODE","1");
        env.put("PYTHONUTF8","1");env.put("PYTHONIOENCODING","utf-8");
        env.put("HOME",home.toString());
        env.put("TMPDIR",ctx.getCacheDir().toString());
    }
    private static String extension(File file) {
        return file.getName().substring(file.getName().lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
    }
    private static File audioTool(Context ctx,Task task,List<String> options,File output)throws Exception {
        acquire(task,audioProcessing);try{return audioToolRaw(ctx,task,options,output);}finally{audioProcessing.release();}
    }
    private static File audioToolRaw(Context ctx,Task task,List<String> options,File output)throws Exception {
        File home=setup(ctx);task.check();
        List<String> args=new ArrayList<>(Arrays.asList(ctx.getApplicationInfo().nativeLibraryDir+"/libffmpeg.so","-nostdin","-y","-v","error"));
        args.addAll(options);args.add(output.getPath());
        ProcessBuilder pb=new ProcessBuilder(args).redirectErrorStream(true);configure(ctx,home,pb);
        Process p=pb.start();
        boolean ok=false;
        try {
            task.attach(p);
            try(InputStream in=p.getInputStream()){byte[] b=new byte[8192];while(in.read(b)!=-1)task.check();}
            int exit=p.waitFor();task.check();
            if(exit!=0||!output.isFile()||output.length()==0) {
                android.util.Log.w("LinkDropAudio","FFmpeg audio processing exit="+exit);
                throw new IOException("Audio postprocessing failed.");
            }
            ok=true;return output;
        }finally{task.detach(p);p.destroy();if(!ok)output.delete();}
    }
    static File convertMusic(Context ctx,Task task,File file,String quality)throws Exception {
        String ext=AudioQuality.extension(quality);if(ext==null)return file;
        File output=new File(file.getParentFile(),"converted."+ext);
        List<String> args=new ArrayList<>(Arrays.asList("-i",file.getPath(),"-map","0:a:0","-vn"));
        args.addAll(AudioQuality.encoding(quality));
        return audioTool(ctx,task,args,output);
    }
    static File normalizeCover(File artwork)throws IOException {
        if(artwork==null)return null;
        android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();bounds.inJustDecodeBounds=true;
        android.graphics.BitmapFactory.decodeFile(artwork.getPath(),bounds);
        if(bounds.outWidth<=0||bounds.outHeight<=0)throw new IOException("Invalid cover");
        android.graphics.BitmapFactory.Options opts=new android.graphics.BitmapFactory.Options();opts.inSampleSize=1;
        while(Math.max(bounds.outWidth,bounds.outHeight)/opts.inSampleSize>512)opts.inSampleSize*=2;
        android.graphics.Bitmap image=android.graphics.BitmapFactory.decodeFile(artwork.getPath(),opts);
        if(image==null)throw new IOException("Invalid cover");
        File jpg=new File(artwork.getParentFile(),"cover.jpg");
        try(OutputStream out=new FileOutputStream(jpg)){
            if(!image.compress(android.graphics.Bitmap.CompressFormat.JPEG,85,out))throw new IOException("Invalid cover");
        }finally{image.recycle();}
        return jpg;
    }
    private static synchronized File mutagenWheel(Context ctx,File home)throws IOException {
        File wheel=new File(home,"mutagen-1.47.0.whl");
        if(wheel.isFile()&&wheel.length()==194391)return wheel;
        File temp=new File(home,"mutagen.partial");
        try{
            try(InputStream in=ctx.getAssets().open("mutagen.whl");OutputStream out=new FileOutputStream(temp)){copy(in,out);}
            if(temp.length()!=194391)throw new IOException("Invalid metadata runtime");
            Files.move(temp.toPath(),wheel.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return wheel;
        }finally{temp.delete();}
    }
    private static File tagMp4(Context ctx,Task task,File file,File artwork,JSONObject track)throws Exception{
        acquire(task,audioProcessing);try{return tagMp4Raw(ctx,task,file,artwork,track);}finally{audioProcessing.release();}
    }
    private static File tagMp4Raw(Context ctx,Task task,File file,File artwork,JSONObject track)throws Exception{
        File home=setup(ctx);task.check();
        File output=File.createTempFile("tagged-","."+extension(file),file.getParentFile());
        File wheel=mutagenWheel(ctx,home);
        String script=text(ctx.getAssets().open("tag_mp4.py"));
        String nativeDir=ctx.getApplicationInfo().nativeLibraryDir;
        File tagInput=new File(file.getParentFile(),"tag-input.json");
        Files.write(tagInput.toPath(),track.toString().getBytes(StandardCharsets.UTF_8));
        List<String> cmd=Arrays.asList(nativeDir+"/libpython.so","-u","-c",script,wheel.getPath(),file.getPath(),output.getPath(),artwork==null?"":artwork.getPath(),"@"+tagInput.getPath());
        ProcessBuilder pb=new ProcessBuilder(cmd).redirectErrorStream(true);configure(ctx,home,pb);
        Process p=pb.start();boolean ok=false;
        try{
            task.attach(p);
            try(InputStream in=p.getInputStream()){byte[] b=new byte[4096];while(in.read(b)!=-1)task.check();}
            int exit=p.waitFor();task.check();
            if(exit!=0||output.length()==0)throw new IOException("Direct audio tagging failed");
            ok=true;return output;
        }finally{task.detach(p);p.destroy();tagInput.delete();if(!ok)output.delete();}
    }
    static JSONObject localLyricsInfo(Context ctx,Task task,File file)throws Exception{
        File home=setup(ctx);File wheel=mutagenWheel(ctx,home);
        String script=text(ctx.getAssets().open("read_lyrics.py"));
        ProcessBuilder pb=new ProcessBuilder(ctx.getApplicationInfo().nativeLibraryDir+"/libpython.so","-u","-c",script,wheel.getPath(),file.getPath()).redirectErrorStream(true);
        configure(ctx,home,pb);Process process=pb.start();
        try{task.attach(process);String result;try(InputStream in=process.getInputStream()){ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){task.check();if(bytes.size()+n>450000)throw new IOException("Lyrics too large");bytes.write(b,0,n);}result=bytes.toString("UTF-8");}int status=process.waitFor();task.check();if(status!=0)throw new IOException("Lyrics metadata reader failed (LD-TAG-READ)");return new JSONObject(result);}
        finally{task.detach(process);process.destroyForcibly();}
    }
    static String normalizeLyrics(String value){
        return java.text.Normalizer.normalize(value.replace("\r\n","\n").replace('\r','\n'),java.text.Normalizer.Form.NFC).trim();
    }
    static boolean lyricsMatch(String expected,String actual){return !expected.isEmpty()&&normalizeLyrics(expected).equals(normalizeLyrics(actual));}
    static File embedLyrics(Context ctx,Task task,File file,JSONObject track)throws Exception{
        File candidate=tagMp4(ctx,task,file,null,track);
        try{
            JSONObject read=localLyricsInfo(ctx,task,candidate);
            if(!lyricsMatch(track.optString("lyrics"),read.optString("plain")))throw new IOException("Lyrics read-back mismatch (LD-TAG-VERIFY)");
            if(track.has("syncedLyrics")&&read.optString("synced").isEmpty())throw new IOException("Synced lyrics missing (LD-TAG-SYNC)");
            return candidate;
        }catch(Exception ex){candidate.delete();throw ex;}
    }
    static File tagMusic(Context ctx,Task task,File file,File artwork,JSONObject track)throws Exception{
        String ext=extension(file);
        if(ext.matches("m4a|mp4|mp3|flac|opus|ogg")){
            try{return tagMp4(ctx,task,file,artwork,track);}
            catch(Exception ex){task.check();if(ex instanceof InterruptedException)throw ex;android.util.Log.w("LinkDropAudio","Direct audio tagging failed; using FFmpeg fallback");}
        }
        if(!ext.matches("mp3|m4a|mp4|opus|ogg|flac|webm|aac|wav|mka|alac"))throw new IOException("Unsupported audio container");
        File output=File.createTempFile("tagged-","."+ext,file.getParentFile());
        boolean ogg=ext.equals("opus")||ext.equals("ogg");
        boolean attached=ext.matches("mp3|m4a|mp4|flac|alac");
        if(artwork!=null&&!ogg&&!attached)throw new IOException("Cover embedding unavailable for this container.");
        List<String> args=new ArrayList<>(Arrays.asList("-i",file.getPath()));
        if(artwork!=null&&attached)args.addAll(Arrays.asList("-f","image2","-pattern_type","none","-i",artwork.getPath()));
        args.addAll(Arrays.asList("-map","0:a:0","-c:a","copy"));
        if(ext.equals("mp3"))args.addAll(Arrays.asList("-id3v2_version","3"));
        if(artwork!=null&&ogg)args.addAll(Arrays.asList("-metadata:s:a:0","METADATA_BLOCK_PICTURE="+pictureTag(artwork)));
        if(artwork!=null&&attached)args.addAll(Arrays.asList("-map","1:v:0","-c:v","copy","-disposition:v:0","attached_pic","-metadata:s:v:0","title=Album cover","-metadata:s:v:0","comment=Cover (front)"));
        for(String key:Arrays.asList("title","artist","album","lyrics"))if(!track.optString(key).isEmpty()){
            if(track.optString(key).getBytes(StandardCharsets.UTF_8).length>100000)throw new IOException("Metadata exceeds process argument limit");
            args.addAll(Arrays.asList(ogg?"-metadata:s:a:0":"-metadata",key+"="+track.optString(key)));
        }
        if(!track.optString("trackUrl").isEmpty())args.addAll(Arrays.asList(ogg?"-metadata:s:a:0":"-metadata","comment="+track.optString("trackUrl")));
        if(ext.equals("m4a")||ext.equals("mp4"))args.addAll(Arrays.asList("-f","mp4"));
        return audioTool(ctx,task,args,output);
    }
    private static String pictureTag(File artwork)throws IOException {
        // Normalize and bound artwork so the Ogg comment fits Android's process argument limit.
        android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();bounds.inJustDecodeBounds=true;
        android.graphics.BitmapFactory.decodeFile(artwork.getPath(),bounds);
        if(bounds.outWidth<=0||bounds.outHeight<=0)throw new IOException("Invalid cover image");
        android.graphics.BitmapFactory.Options opts=new android.graphics.BitmapFactory.Options();opts.inSampleSize=1;
        while(Math.max(bounds.outWidth,bounds.outHeight)/opts.inSampleSize>512)opts.inSampleSize*=2;
        android.graphics.Bitmap image=android.graphics.BitmapFactory.decodeFile(artwork.getPath(),opts);
        if(image==null)throw new IOException("Invalid cover image");
        try {
            ByteArrayOutputStream jpeg=new ByteArrayOutputStream();int quality=80;
            do{jpeg.reset();image.compress(android.graphics.Bitmap.CompressFormat.JPEG,quality,jpeg);quality-=10;}while(jpeg.size()>64000&&quality>=20);
            if(jpeg.size()>64000)throw new IOException("Cover too large");
            ByteArrayOutputStream block=new ByteArrayOutputStream();DataOutputStream d=new DataOutputStream(block);
            byte[] mime="image/jpeg".getBytes(StandardCharsets.US_ASCII);d.writeInt(3);d.writeInt(mime.length);d.write(mime);d.writeInt(0);d.writeInt(image.getWidth());d.writeInt(image.getHeight());d.writeInt(24);d.writeInt(0);d.writeInt(jpeg.size());jpeg.writeTo(d);d.flush();
            return android.util.Base64.encodeToString(block.toByteArray(),android.util.Base64.NO_WRAP);
        }finally{image.recycle();}
    }
    private static BufferedReader reader(InputStream in) {
        return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
    }
}
