package app.linkdrop;
import android.content.Context;
import android.os.SystemClock;
import android.webkit.WebResourceResponse;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

final class Social {
    interface Progress{void update(long bytes,long total);}
    private static final long TTL=120000;
    static final class Entry{
        final String url,ext,thumb,key;final int index;final long bytes;final String kind;
        Entry(String url,String ext,String thumb,String key,int index,long bytes,String kind){this.url=url;this.ext=ext;this.thumb=thumb;this.key=key;this.index=index;this.bytes=bytes;this.kind=kind;}
    }
    static final class Post{
        final ArrayList<Entry> entries=new ArrayList<>();String caption="",author="";long at;
    }
    private static final LinkedHashMap<String,Post> cache=new LinkedHashMap<>(16,.75f,true);
    private static final LinkedHashMap<String,String> thumbs=new LinkedHashMap<>(64,.75f,true);
    private static final Object[] locks=new Object[16];
    static{for(int i=0;i<locks.length;i++)locks[i]=new Object();}
    static String key(String s)throws Exception{byte[] d=MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));StringBuilder b=new StringBuilder();for(byte x:d)b.append(String.format(Locale.ROOT,"%02x",x&255));return b.toString();}
    static String clean(String s,int max){return s==null?"":s.substring(0,Math.min(max,s.length())).trim();}
    static String safeError(String raw){
        String s=raw.toLowerCase(Locale.ROOT);if(s.contains("429")||s.contains("rate limit")||s.contains("too many requests"))return "The platform is limiting requests. Retry later. (LD-RATE)";
        if(s.contains("login")||s.contains("sign in")||s.contains("private")||s.contains("authentication")||s.contains("cookies required"))return "This post is not accessible without authentication. (LD-AUTH)";
        if(s.contains("403")||s.contains("forbidden"))return "The platform declined the request. (LD-HTTP)";
        if(s.contains("captcha")||s.contains("verification"))return "The platform requires verification. (LD-VERIFY)";
        if(s.contains("timeout")||s.contains("connection"))return "Could not connect to the platform. (LD-NETWORK)";
        return "No accessible media could be extracted from this post. (LD-SOCIAL)";
    }
    static String ext(String url,JSONObject m){String e=m.optString("extension").toLowerCase(Locale.ROOT);if(e.equals("jpeg"))e="jpg";if(Arrays.asList("jpg","png","webp","gif","mp4","webm").contains(e))return e;
        try{String p=URI.create(url).getPath();int dot=p.lastIndexOf('.');if(dot>=0){e=p.substring(dot+1).toLowerCase(Locale.ROOT);if(e.equals("jpeg"))e="jpg";if(Arrays.asList("jpg","png","webp","gif","mp4","webm").contains(e))return e;}
            if(url.startsWith("https://pbs.twimg.com/media/")){String q=URI.create(url).getRawQuery();if(q!=null)for(String x:q.split("&"))if(x.startsWith("format=")){e=x.substring(7);if(e.equals("jpeg"))e="jpg";if(Arrays.asList("jpg","png","webp").contains(e))return e;}}
        }catch(RuntimeException ignored){}return "";
    }
    static Post parse(String raw)throws Exception{
        JSONArray arr=new JSONArray(raw);Post p=new Post();Set<String> seen=new HashSet<>();
        for(int n=0;n<arr.length()&&p.entries.size()<50;n++){
            JSONArray row=arr.optJSONArray(n);if(row==null||row.length()<3||row.optInt(0)!=3)continue;
            String url=row.optString(1);if(!SocialUrl.cdn(url))continue;JSONObject m=row.optJSONObject(2);if(m==null)continue;
            String ext=ext(url,m);if(ext.isEmpty())continue;String kind=ext.equals("gif")?"animated":Arrays.asList("mp4","webm").contains(ext)?"video":"photo";
            if(m.optString("type").equals("animated_gif"))kind="animated";
            String stable=URI.create(url).getHost()+URI.create(url).getRawPath()+"|"+ext;
            String id=key(stable);if(!seen.add(id))continue;
            if(p.caption.isEmpty())p.caption=clean(m.optString("description",m.optString("content",m.optString("caption",m.optString("text","")))),4000);
            if(p.author.isEmpty()){JSONObject author=m.optJSONObject("author");if(author==null)author=m.optJSONObject("user");p.author=clean(author==null?m.optString("username",m.optString("owner_username","")):author.optString("name",author.optString("username","")),100);}
            String thumb=kind.equals("photo")?url:m.optString("thumbnail",m.optString("preview_url",""));if(!SocialUrl.cdn(thumb))thumb="";
            p.entries.add(new Entry(url,ext,thumb,id,p.entries.size(),Math.max(0,m.optLong("filesize",0)),kind));
        }
        if(p.entries.isEmpty())throw new IOException("This post has no accessible supported media. (LD-SOCIAL)");
        p.at=SystemClock.elapsedRealtime();return p;
    }
    private static Post get(Context ctx,Engine.Task task,String url,boolean refresh)throws Exception{
        if(!SocialUrl.supported(url)||!url.equals(SocialUrl.normalize(url)))throw new IOException("Invalid social post link.");
        Object lock=locks[(url.hashCode()&Integer.MAX_VALUE)%locks.length];
        synchronized(lock){
            task.check();synchronized(cache){Post old=cache.get(url);if(!refresh&&old!=null&&SystemClock.elapsedRealtime()-old.at<TTL)return old;}
            Post p=parse(Engine.gallery(ctx,task,url));synchronized(cache){cache.put(url,p);while(cache.size()>20)cache.remove(cache.keySet().iterator().next());}
            return p;
        }
    }
    static String thumb(String url)throws Exception{if(!SocialUrl.cdn(url))return "";String id=key(url);synchronized(thumbs){thumbs.put(id,url);while(thumbs.size()>300)thumbs.remove(thumbs.keySet().iterator().next());}return "social-thumb/"+id;}
    static JSONObject inspect(Context ctx,Engine.Task task,String url)throws Exception{
        if(url.contains("instagram.com/reel/")||url.contains("instagram.com/tv/")){
            try{return videoFormats(ctx,task,url);}catch(Exception e){task.check();String m=e.getMessage();if(m!=null&&(m.contains("LD-RATE")||m.contains("LD-AUTH")||m.contains("LD-VERIFY")||m.contains("LD-HTTP")||m.contains("LD-ACCESS")))throw new IOException(m.replace("YouTube","Instagram"));}
        }
        Post p;
        try{p=get(ctx,task,url,false);}catch(IOException e){
            task.check();String m=e.getMessage();if(m==null||!m.contains("LD-SOCIAL"))throw e;
            return videoFormats(ctx,task,url);
        }
JSONArray list=new JSONArray();String platform=SocialUrl.platform(url);String title=p.caption.isEmpty()?(platform.equals("instagram")?"Instagram post":"X post"):clean(p.caption,100);
        for(Entry e:p.entries)list.put(Video.obj("key",e.key,"index",e.index,"kind",e.kind,"ext",e.ext,"bytes",e.bytes,"thumbnail",thumb(e.thumb),"label",(e.kind.equals("photo")?"Photo":e.kind.equals("animated")?"Animated media":"Video")+" "+(e.index+1)));
        return Video.obj("url",url,"title",title,"channel",p.author,"description",p.caption,"platform",platform,"socialItems",list,"thumbnail",list.getJSONObject(0).optString("thumbnail"),"video",new JSONArray(),"audio",new JSONArray());
    }
    private static JSONObject videoFormats(Context ctx,Engine.Task task,String url)throws Exception{
        try{
            String raw=Engine.lookup(ctx,task,Arrays.asList("--dump-single-json","--skip-download","--",url));
            JSONObject info=new JSONObject(raw);if(info.has("entries"))throw new IOException("Multiple video results require the original-media adapter. (LD-SOCIAL)");
            JSONObject result=Video.choices(info,url);String platform=SocialUrl.platform(url);
            result.put("platform",platform);result.put("description",clean(info.optString("description"),4000));Engine.rememberInfo(url,raw);return result;
        }catch(Exception e){task.check();String message=e.getMessage();if(message!=null&&message.matches("(?s).*\\(LD-[A-Z]+\\).*"))throw new IOException(message.replace("YouTube",SocialUrl.platform(url).equals("instagram")?"Instagram":"X"));throw new IOException("No accessible video formats were returned. (LD-SOCIAL)");}
    }
    static JSONObject option(JSONObject media,int index,String quality,boolean caption)throws Exception{
        JSONArray list=media.getJSONArray("socialItems");JSONObject item=list.getJSONObject(index);String kind=item.getString("kind");boolean audio=quality.equals("mp3")&&kind.equals("video");
        String mode=audio?"socialAudio":kind.equals("photo")?"socialPhoto":kind.equals("animated")&&item.optString("ext").equals("gif")?"socialGif":"socialVideo";
        return Video.obj("mode",mode,"selector",item.getString("key"),"label",audio?"MP3 conversion":"Original "+item.getString("ext").toUpperCase(Locale.ROOT),"ext",audio?"mp3":item.getString("ext"),"sourceIndex",index,"itemTitle",media.optString("title")+" - "+item.getString("label"),"itemThumbnail",item.optString("thumbnail"),"caption",caption?media.optString("description"):"","platform",media.optString("platform"));
    }
    static boolean isOption(JSONObject o){return o.optString("mode").startsWith("social");}
    private static HttpURLConnection connect(String url)throws Exception{
        for(int i=0;i<=3;i++){
            if(!SocialUrl.cdn(url))throw new IOException("Unexpected media host. (LD-SOCIAL)");
            HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();c.setInstanceFollowRedirects(false);c.setConnectTimeout(15000);c.setReadTimeout(20000);c.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36");c.setRequestProperty("Accept","image/*,video/*,application/octet-stream;q=0.9,*/*;q=0.5");String host=URI.create(url).getHost().toLowerCase(Locale.ROOT);c.setRequestProperty("Referer",host.endsWith(".cdninstagram.com")||host.endsWith(".fbcdn.net")?"https://www.instagram.com/":"https://x.com/");int status=c.getResponseCode();
            if(status==301||status==302||status==303||status==307||status==308){String location=c.getHeaderField("Location");c.disconnect();if(location==null)throw new IOException("Invalid media redirect.");url=URI.create(url).resolve(location).toString();continue;}
            if(status==200)return c;c.disconnect();throw new IOException(safeError("HTTP "+status));
        }throw new IOException("Too many redirects.");
    }
    static WebResourceResponse thumbnail(String id){String url;synchronized(thumbs){url=thumbs.get(id);}if(url==null)return null;HttpURLConnection c=null;try{c=connect(url);String mime=c.getContentType();if(mime==null||!mime.startsWith("image/"))return null;
        ByteArrayOutputStream out=new ByteArrayOutputStream();try(InputStream in=c.getInputStream()){byte[] b=new byte[32768];int n;while((n=in.read(b))!=-1){if(out.size()+n>8*1024*1024)return null;out.write(b,0,n);}}
        return new WebResourceResponse(mime.split(";")[0],null,new ByteArrayInputStream(out.toByteArray()));
    }catch(Exception e){return null;}finally{if(c!=null)c.disconnect();}}
    static File download(Context ctx,Engine.Task task,String post,JSONObject option,File dir,Progress progress)throws Exception{
        Post p=get(ctx,task,post,false);Entry found=null;for(Entry e:p.entries)if(e.key.equals(option.optString("selector"))){found=e;break;}
        if(found==null)throw new IOException("The selected media changed. Look up the post again.");Entry e=found;
        File dest=new File(dir,"media."+e.ext);task.check();HttpURLConnection c;
        try{c=connect(e.url);}catch(IOException first){
            String message=first.getMessage();if(message==null||!message.contains("LD-HTTP"))throw first;
            task.check();Post refreshed=get(ctx,task,post,true);Entry fresh=null;
            for(Entry candidate:refreshed.entries)if(candidate.key.equals(e.key)){fresh=candidate;break;}
            if(fresh==null)throw first;
            c=connect(fresh.url);
        }
        long expected=c.getContentLengthLong(),bytes=0;
        try{String mime=c.getContentType();if(mime==null||(!mime.startsWith("image/")&&!mime.startsWith("video/")&&!mime.startsWith("application/octet-stream")))throw new IOException("Unexpected response instead of media.");
            try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(dest)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){task.check();bytes+=n;if(bytes>2L*1024*1024*1024)throw new IOException("Media exceeds the supported size.");out.write(b,0,n);progress.update(bytes,expected);}}
            task.check();if(bytes==0||(expected>0&&bytes!=expected))throw new IOException("Incomplete media download.");
        }finally{c.disconnect();}
        if(option.optString("mode").equals("socialAudio")){File audio=Engine.convertMusic(ctx,task,dest,"mp3-320");if(audio==null||!audio.isFile())throw new IOException("Audio conversion unavailable.");return audio;}
        return dest;
    }
    private Social(){}
}
