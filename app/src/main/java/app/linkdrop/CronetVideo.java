package app.linkdrop;

import android.content.Context;
import android.net.http.HttpEngine;
import android.net.http.HttpException;
import android.net.http.UrlRequest;
import android.net.http.UrlResponseInfo;
import android.os.SystemClock;
import org.json.JSONObject;
import java.io.*;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

/** Android's platform Cronet stack. Only the validated extractor's direct video URL is accepted.
 * An HTTP/3 label is shown only when the response actually negotiated it. */
final class CronetVideo {
    private static HttpEngine engine;
    private static synchronized HttpEngine engine(Context context){
        if(engine==null)engine=new HttpEngine.Builder(context.getApplicationContext())
            .setEnableQuic(true).setEnableHttp2(true).build();
        return engine;
    }

    static boolean download(Context ctx,Engine.Task task,File folder,JSONObject format,Engine.DirectProgress progress)throws Exception{
        task.check();
        String url=format.optString("url");URI uri=DirectFilePolicy.parse(url);
        if(uri==null||!"https".equalsIgnoreCase(uri.getScheme())||!uri.getHost().toLowerCase(Locale.ROOT).endsWith(".googlevideo.com"))return false;
        JSONObject headers=format.optJSONObject("headers");
        long expected=format.optLong("media_size");
        final HttpEngine transport;
        try{transport=engine(ctx);}catch(RuntimeException|LinkageError e){return false;}
        File partial=new File(folder,"cronet.part"),output=new File(folder,"data.part");
        Files.deleteIfExists(partial.toPath());
        ExecutorService executor=Executors.newSingleThreadExecutor();
        CountDownLatch finished=new CountDownLatch(1);
        final class Receiver extends UrlRequest.Callback {
            final ByteBuffer buffer=ByteBuffer.allocateDirect(256*1024);
            final byte[] block=new byte[256*1024];
            volatile long count,total,last=SystemClock.elapsedRealtime();
            long lastReport=last;
            volatile boolean success,unsupported;
            volatile String error,label="Cronet";
            OutputStream stream;
            void close(){if(stream!=null)try{stream.close();}catch(IOException e){error="Cronet could not save media.";}finally{stream=null;}}
            void stop(UrlRequest request,String reason,boolean retry){error=reason;unsupported=retry;request.cancel();}
            @Override public void onRedirectReceived(UrlRequest request,UrlResponseInfo info,String next){
                stop(request,"Redirect requires gateway validation.",true);
            }
            @Override public void onResponseStarted(UrlRequest request,UrlResponseInfo info)throws Exception{
                int status=info.getHttpStatusCode();
                if(status!=200){
                    stop(request,status==429?"The media server is limiting requests. (LD-RATE)":
                        status==401||status==403?"Media access denied. (LD-HTTP)":"Unsupported media response.",false);
                    return;
                }
                Map<String,List<String>> map=info.getHeaders().getAsMap();
                String encoding=header(map,"Content-Encoding"),type=header(map,"Content-Type"),size=header(map,"Content-Length");
                if((!encoding.isEmpty()&&!"identity".equalsIgnoreCase(encoding))||type.toLowerCase(Locale.ROOT).contains("html")
                        ||!header(map,"Content-Range").isEmpty()){
                    stop(request,"Unsupported media encoding or partial response.",true);return;
                }
                long declared=DownloadStats.number(size);
                if(declared<=0||(expected>0&&expected!=declared)){
                    stop(request,"Cannot verify exact Cronet file size.",true);return;
                }
                if(declared>(Long.MAX_VALUE-32*TurboPolicy.MIB)/2||folder.getUsableSpace()<2*declared+32*TurboPolicy.MIB){
                    stop(request,"Not enough storage for Cronet transfer.",false);return;
                }
                total=declared;String protocol=info.getNegotiatedProtocol();
                label=protocol!=null&&protocol.startsWith("h3")?"Cronet · HTTP/3":
                    protocol!=null&&protocol.startsWith("quic")?"Cronet · QUIC":
                    "h2".equals(protocol)?"Cronet · HTTP/2":"http/1.1".equals(protocol)?"Cronet · HTTP/1.1":"Cronet";
                stream=new BufferedOutputStream(new FileOutputStream(partial),block.length);
                progress.update(0,total,label);last=SystemClock.elapsedRealtime();request.read(buffer);
            }
            @Override public void onReadCompleted(UrlRequest request,UrlResponseInfo info,ByteBuffer data)throws Exception{
                data.flip();int n=data.remaining();
                if(count>total-n){stop(request,"Cronet response exceeded declared size.",false);return;}
                data.get(block,0,n);stream.write(block,0,n);count+=n;
                long now=SystemClock.elapsedRealtime();if(now-lastReport>=500){progress.update(count,total,label);lastReport=now;}
                last=now;data.clear();request.read(data);
            }
            @Override public void onSucceeded(UrlRequest request,UrlResponseInfo info){
                close();success=error==null&&total>0&&count==total&&partial.length()==total;
                if(!success&&error==null)error="Cronet media length verification failed.";
                finished.countDown();
            }
            @Override public void onFailed(UrlRequest request,UrlResponseInfo info,HttpException ex){
                close();if(error==null)error="Cronet transfer failed. Check your connection. (LD-NETWORK)";finished.countDown();
            }
            @Override public void onCanceled(UrlRequest request,UrlResponseInfo info){close();finished.countDown();}
        }
        Receiver receiver=new Receiver();UrlRequest request=null;boolean ok=false;
        try{
            UrlRequest.Builder builder=transport.newUrlRequestBuilder(url,executor,receiver);
            builder.addHeader("Accept-Encoding","identity");
            if(headers!=null)for(Iterator<String> i=headers.keys();i.hasNext();){
                String name=i.next(),value=headers.getString(name);
                if(!Arrays.asList("user-agent","accept","accept-language","sec-fetch-mode").contains(name.toLowerCase(Locale.ROOT))
                    ||value.length()>2048||value.chars().anyMatch(ch->ch<32||ch>126))return false;
                builder.addHeader(name,value);
            }
            request=builder.build();request.start();
            while(!finished.await(250,TimeUnit.MILLISECONDS)){
                task.check();
                if(SystemClock.elapsedRealtime()-receiver.last>30000){request.cancel();throw new IOException("Cronet transfer timed out. (LD-NETWORK)");}
            }
            task.check();
            if(receiver.unsupported&&receiver.count==0)return false;
            if(!receiver.success)throw new IOException(receiver.error==null?"Cronet transfer canceled.":receiver.error);
            Files.move(partial.toPath(),output.toPath());ok=true;
            progress.update(receiver.count,receiver.total,receiver.label);return true;
        }finally{
            if(request!=null&&!request.isDone())request.cancel();
            boolean interrupted=Thread.interrupted();
            try{if(request!=null)finished.await(5,TimeUnit.SECONDS);}catch(InterruptedException e){interrupted=true;}
            executor.shutdownNow();
            try{executor.awaitTermination(5,TimeUnit.SECONDS);}catch(InterruptedException e){interrupted=true;}
            if(!ok)Files.deleteIfExists(partial.toPath());
            if(interrupted)Thread.currentThread().interrupt();
        }
    }
    private static String header(Map<String,List<String>> map,String name){
        String result="";boolean found=false;
        for(Map.Entry<String,List<String>> item:map.entrySet())if(name.equalsIgnoreCase(item.getKey())){
            if(found||item.getValue().size()!=1)return "invalid";
            found=true;result=item.getValue().get(0);
        }
        return result;
    }
    private CronetVideo(){}
}
