package app.linkdrop;

import android.content.Context;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Public metadata only. Spotify URLs are identifiers, not downloadable media URLs. */
final class Music {
    private static final Pattern LINK=Pattern.compile("(?i)(?<![\\w.@/-])(?:https?://)?open\\.spotify\\.com/(?:intl-[a-z-]+/)?(track|album|playlist)/([A-Za-z0-9]{22})(?![A-Za-z0-9])");
    static String url(String s) {
        if(s==null||s.length()>16384)return null;
        Matcher m=LINK.matcher(s);return m.find()?"https://open.spotify.com/"+m.group(1).toLowerCase(Locale.ROOT)+"/"+m.group(2):null;
    }
    static boolean isMusic(String s){return s!=null&&s.startsWith("https://open.spotify.com/");}
    private static String enc(String s)throws Exception{return URLEncoder.encode(s,"UTF-8");}
    private static String get(String url, Engine.Task task)throws Exception {
        task.check(); HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(7000);c.setReadTimeout(9000);
        c.setRequestProperty("User-Agent","LinkDrop/1.2 (https://github.com/Aniket-Man/Linkdrop-)");
        try {if(c.getResponseCode()!=200)throw new IOException("Metadata service unavailable (HTTP "+c.getResponseCode()+").");
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){task.check();if(out.size()+n>3_000_000)throw new IOException("Metadata response too large.");out.write(b,0,n);}return out.toString("UTF-8");}
        }finally{c.disconnect();}
    }
    private static JSONObject entity(String html)throws Exception{
        Matcher m=Pattern.compile("<script\\b[^>]*id=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>",Pattern.DOTALL|Pattern.CASE_INSENSITIVE).matcher(html);
        if(!m.find())throw new IOException("Spotify did not expose track details for this link.");
        JSONObject p=new JSONObject(m.group(1)).optJSONObject("props");
        JSONObject page=p==null?null:p.optJSONObject("pageProps");
        JSONObject state=page==null?null:page.optJSONObject("state");
        JSONObject data=state==null?null:state.optJSONObject("data");
        JSONObject e=data==null?null:data.optJSONObject("entity");
        if(e==null)throw new IOException("Spotify metadata layout changed or the playlist is unavailable.");return e;
    }
    private static String norm(String s){return Normalizer.normalize(s,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+"," ").trim();}
    private static boolean contains(String a,String b){return !b.isEmpty()&&(" "+norm(a)+" ").contains(" "+norm(b)+" ");}
    private static JSONObject track(JSONObject e)throws Exception{
        String title=e.optString("title",e.optString("name","")).trim(),artist=e.optString("subtitle","").trim();
        if(artist.isEmpty()){
            JSONArray a=e.optJSONArray("artists");if(a!=null&&a.length()>0&&a.optJSONObject(0)!=null)artist=a.optJSONObject(0).optString("name","");
        }
        if(title.isEmpty()||artist.isEmpty())return null;
        long ms=e.optLong("duration",e.optLong("durationMs",0));
        String uri=e.optString("uri",""),trackUrl=uri.matches("spotify:track:[A-Za-z0-9]{22}")?"https://open.spotify.com/track/"+uri.substring(14):"";
        if(trackUrl.isEmpty()&&e.optString("id").matches("[A-Za-z0-9]{22}"))trackUrl="https://open.spotify.com/track/"+e.optString("id");
        String album=e.optString("albumName","");
        if(album.isEmpty())for(String k:Arrays.asList("album","albumOfTrack")){
            JSONObject a=e.optJSONObject(k);if(a!=null&&!a.optString("name","").isEmpty()){album=a.optString("name");break;}
        }
        JSONObject t=Video.obj("title",title,"artist",artist,"duration",ms/1000,"album",album,"trackUrl",trackUrl);
        String isrc=e.optString("isrc");
        JSONObject identifiers=e.optJSONObject("external_ids");if(identifiers!=null&&isrc.isEmpty())isrc=identifiers.optString("isrc");
        isrc=validIsrc(isrc);if(!isrc.isEmpty())t.put("isrc",isrc);
        String image=entityArtwork(e);
        if(!image.isEmpty())t.put("artwork",image);
        return t;
    }
    private static boolean needsDetails(JSONObject t){return t.optLong("duration")<=0||t.optString("album").isEmpty();}
    private static boolean sameTrack(JSONObject a,JSONObject b){
        return b!=null&&!norm(a.optString("title")).isEmpty()&&norm(a.optString("title")).equals(norm(b.optString("title")))
            &&!norm(a.optString("artist")).isEmpty()&&norm(a.optString("artist")).equals(norm(b.optString("artist")));
    }
    private static void mergeMissing(JSONObject target,JSONObject from)throws JSONException{
        if(!sameTrack(target,from))return;
        long known=target.optLong("duration"),candidate=from.optLong("duration");
        if(known>0&&candidate>0&&Math.abs(known-candidate)>Math.max(8,known/20))return;
        if(known<=0&&candidate>0)target.put("duration",candidate);
        if(target.optString("album").isEmpty()&&!from.optString("album").isEmpty())target.put("album",from.optString("album"));
        if(target.optString("isrc").isEmpty()&&!validIsrc(from.optString("isrc")).isEmpty())target.put("isrc",validIsrc(from.optString("isrc")));
        if(target.optString("artwork").isEmpty()&&artworkUrl(from.optString("artwork")))target.put("artwork",from.optString("artwork"));
    }
    private static String nameOf(Object v){
        if(v instanceof JSONObject)return ((JSONObject)v).optString("name","").trim();
        if(v instanceof JSONArray){JSONArray a=(JSONArray)v;return a.length()==0?"":nameOf(a.opt(0));}
        return v instanceof String?((String)v).trim():"";
    }
    private static JSONObject recording(Object node,int depth)throws Exception{
        if(node==null||depth>4)return null;
        if(node instanceof JSONArray){
            JSONArray a=(JSONArray)node;for(int i=0;i<Math.min(a.length(),50);i++){JSONObject found=recording(a.opt(i),depth+1);if(found!=null)return found;}return null;
        }
        if(!(node instanceof JSONObject))return null;
        JSONObject j=(JSONObject)node;
        if("MusicRecording".equals(j.optString("@type"))||"https://schema.org/MusicRecording".equals(j.optString("@type"))){
            String title=j.optString("name","").trim(),artist=nameOf(j.opt("byArtist"));
            if(title.isEmpty()||artist.isEmpty())return null;
            long duration=0;
            try{duration=java.time.Duration.parse(j.optString("duration")).getSeconds();}catch(Exception ignored){}
            return Video.obj("title",title,"artist",artist,"album",nameOf(j.opt("inAlbum")),"duration",Math.max(0,duration),"artwork",imageNode(j.opt("image"),0));
        }
        return recording(j.opt("@graph"),depth+1);
    }
    static JSONObject publicTrack(String html)throws Exception{
        // Read only the publicly returned HTML and its structured metadata, not private endpoints.
        try{JSONObject t=track(entity(html));if(t!=null)return t;}catch(Exception ignored){}
        Matcher m=Pattern.compile("(?is)<script\\b([^>]*)>(.*?)</script>").matcher(html);
        while(m.find())if("application/ld+json".equalsIgnoreCase(attribute(m.group(1),"type"))){
            try{JSONObject t=recording(new JSONTokener(m.group(2)).nextValue(),0);if(t!=null)return t;}catch(Exception ignored){}
        }
        return null;
    }
    private static String publicPage(String url,Engine.Task task)throws InterruptedException{
        try{return get(url,task);}catch(InterruptedException ex){throw ex;}catch(Exception ex){task.check();return "";}
    }
    static JSONObject inspect(String url,Engine.Task task)throws Exception{
        String path=URI.create(url).getPath();boolean single=path.startsWith("/track/");
        JSONObject e=null;Exception embedError=null;
        try{e=entity(get("https://open.spotify.com/embed"+path,task));}
        catch(InterruptedException ex){throw ex;}catch(Exception ex){task.check();embedError=ex;}
        JSONArray tracks=new JSONArray();
        String artwork=e==null?"":entityArtwork(e);
        if(single){
            JSONObject t=e==null?null:track(e);
            if(t==null||needsDetails(t)||artwork.isEmpty()){
                String html=publicPage(url,task);
                JSONObject page=publicTrack(html);
                if(t==null)t=page;else mergeMissing(t,page);
                if(artwork.isEmpty())artwork=ogArtwork(html);
            }
            if(t!=null){
                t.put("trackUrl",url);
                t.put("directDetailsChecked",true);
                if(artwork.isEmpty())artwork=t.optString("artwork");
                tracks.put(t);
            }
        }else if(e!=null){
            JSONArray items=e.optJSONArray("trackList");
            if(items!=null)for(int i=0;i<Math.min(items.length(),500);i++){
                JSONObject item=items.optJSONObject(i);if(item==null||!item.optBoolean("isPlayable",true))continue;
                JSONObject t=track(item);if(t!=null)tracks.put(t);
            }
            if(artwork.isEmpty())artwork=ogArtwork(publicPage(url,task));
        }
        if(tracks.length()==0){
            if(embedError!=null&&e==null&&!single)throw embedError;
            throw new IOException("Spotify did not provide usable song details. Try an individual public track link.");
        }
        // oEmbed is an API: only use it after direct webpage sources are exhausted.
        if(artwork.isEmpty())artwork=oembedArtwork(url,task);
        String title=single?tracks.getJSONObject(0).getString("title"):e.optString("title",e.optString("name","Spotify collection"));
        JSONArray options=new JSONArray();
        for(int i=0;i<tracks.length();i++){
            JSONObject t=tracks.getJSONObject(i);
            if(single&&!artwork.isEmpty()&&t.optString("artwork").isEmpty())t.put("artwork",artwork);
            options.put(Video.obj("selector","bestaudio/best","mode","music","label",t.getString("title"),"detail",t.getString("artist"),"ext","","bytes",0,"track",t));
        }
        if(options.length()>1)options.put(Video.obj("mode","batch","label","Download all "+options.length()+" listed tracks","detail","Queued for parallel downloads","ext","","bytes",0));
        return Video.obj("url",url,"title",title,"channel",single?tracks.getJSONObject(0).getString("artist"):tracks.length()+" tracks listed (may be partial)","duration",single?tracks.getJSONObject(0).optLong("duration"):0,"thumbnail",artwork,"album",single?tracks.getJSONObject(0).optString("album"):"","video",new JSONArray(),"audio",options,"musicQualities",new JSONArray(Arrays.asList(AudioQuality.IDS)));
    }
    // Rate-limited enrichment only when duration is missing; never substitute a different song.
    private static long lastApple,lastMB;
    private static synchronized void rateLimit(boolean apple)throws InterruptedException{
        long now=android.os.SystemClock.elapsedRealtime(),last=apple?lastApple:lastMB;
        long wait=(apple?3200:1100)-(now-last);if(wait>0)Thread.sleep(wait);
        if(apple)lastApple=android.os.SystemClock.elapsedRealtime();else lastMB=android.os.SystemClock.elapsedRealtime();
    }
    static void enrich(JSONObject t,Engine.Task task)throws Exception{
        if(!needsDetails(t))return;
        String url=t.optString("trackUrl");
        if(!t.optBoolean("directDetailsChecked")&&url.matches("https://open\\.spotify\\.com/track/[A-Za-z0-9]{22}")){
            try{mergeMissing(t,track(entity(get("https://open.spotify.com/embed"+URI.create(url).getPath(),task))));}
            catch(InterruptedException ex){throw ex;}catch(Exception ex){task.check();}
            if(needsDetails(t))mergeMissing(t,publicTrack(publicPage(url,task)));
            t.put("directDetailsChecked",true);
        }
        if(!needsDetails(t))return;
        String title=t.getString("title"),artist=t.getString("artist");
        // Only missing fields are enriched. Never overwrite direct source metadata.
        try{
            rateLimit(true);task.check();
            JSONArray hits=new JSONObject(get("https://itunes.apple.com/search?entity=song&limit=5&term="+enc(artist+" "+title),task)).optJSONArray("results");
            if(hits!=null){
                ArrayList<JSONObject> matches=new ArrayList<>();
                long known=t.optLong("duration");
                for(int i=0;i<hits.length();i++){
                    JSONObject h=hits.optJSONObject(i);if(h==null||!norm(h.optString("trackName")).equals(norm(title))||!norm(h.optString("artistName")).equals(norm(artist)))continue;
                    long duration=h.optLong("trackTimeMillis")/1000;
                    if(duration>0&&(known<=0||Math.abs(known-duration)<=Math.max(8,known/20)))matches.add(h);
                }
                if(!matches.isEmpty()){
                    long duration=matches.get(0).optLong("trackTimeMillis")/1000;String album=matches.get(0).optString("collectionName");
                    boolean consistentDuration=true,consistentAlbum=!album.isEmpty();
                    for(JSONObject h:matches){if(Math.abs(duration-h.optLong("trackTimeMillis")/1000)>Math.max(8,duration/20))consistentDuration=false;if(!norm(album).equals(norm(h.optString("collectionName"))))consistentAlbum=false;}
                    if(known<=0&&consistentDuration)t.put("duration",duration);
                    if(t.optString("album").isEmpty()&&consistentAlbum&&consistentDuration)t.put("album",album);
                }
            }
        }catch(InterruptedException ex){throw ex;}catch(Exception ex){task.check();}
        if(t.optLong("duration")>0)return;
        try{
            rateLimit(false);task.check();String q=title.replaceAll("[^\\p{L}\\p{N} ]"," ")+" AND artist:"+artist.replaceAll("[^\\p{L}\\p{N} ]"," ");
            JSONArray hits=new JSONObject(get("https://musicbrainz.org/ws/2/recording/?fmt=json&limit=5&query="+enc(q),task)).optJSONArray("recordings");
            long duration=0;boolean consistent=true;
            if(hits!=null)for(int i=0;i<hits.length();i++){
                JSONObject h=hits.optJSONObject(i);if(h==null||!norm(h.optString("title")).equals(norm(title)))continue;
                JSONArray ac=h.optJSONArray("artist-credit");JSONObject a=ac==null?null:ac.optJSONObject(0);
                if(a==null||!norm(a.optString("name")).equals(norm(artist))||h.optLong("length")<=0)continue;
                long next=h.optLong("length")/1000;
                if(duration==0)duration=next;else if(Math.abs(duration-next)>Math.max(8,duration/20))consistent=false;
            }
            if(duration>0&&consistent)t.put("duration",duration);
        }catch(InterruptedException ex){throw ex;}catch(Exception ex){task.check();}
    }
    static boolean artworkUrl(String value) {
        return value!=null&&value.matches("https://(?:i\\.scdn\\.co|image-cdn-(?:ak|fa)\\.spotifycdn\\.com)/image/[A-Za-z0-9]{12,128}");
    }
    private static String imageNode(Object node,int depth){
        if(depth>5||node==null)return "";
        if(node instanceof String){String u=(String)node;return artworkUrl(u)?u:"";}
        if(node instanceof JSONObject){
            JSONObject j=(JSONObject)node;
            for(String k:Arrays.asList("url","sources","image","images","coverArt")){
                String u=imageNode(j.opt(k),depth+1);if(!u.isEmpty())return u;
            }
        }else if(node instanceof JSONArray){
            JSONArray a=(JSONArray)node;
            for(int i=0;i<Math.min(30,a.length());i++){String u=imageNode(a.opt(i),depth+1);if(!u.isEmpty())return u;}
        }
        return "";
    }
    static String entityArtwork(JSONObject e){
        for(String k:Arrays.asList("coverArt","visualIdentity","images","image","artwork","albumCover")){
            String u=imageNode(e.opt(k),0);if(!u.isEmpty())return u;
        }
        for(String k:Arrays.asList("album","albumOfTrack")){
            JSONObject a=e.optJSONObject(k);
            if(a!=null)for(String field:Arrays.asList("coverArt","images","image")){
                String u=imageNode(a.opt(field),0);if(!u.isEmpty())return u;
            }
        }
        return "";
    }
    private static String oembedArtwork(String url,Engine.Task task)throws InterruptedException {
        try{String a=new JSONObject(get("https://open.spotify.com/oembed?url="+enc(url),task)).optString("thumbnail_url");return artworkUrl(a)?a:"";}
        catch(InterruptedException ex){throw ex;}catch(Exception ex){task.check();return "";}
    }
    private static String attribute(String tag,String key) {
        Matcher m=Pattern.compile("(?i)(?:^|\\s)"+key+"\\s*=\\s*([\\\"'])(.*?)\\1",Pattern.DOTALL).matcher(tag);
        return m.find()?m.group(2):"";
    }
    static String ogArtwork(String html) {
        Matcher m=Pattern.compile("(?is)<meta\\b[^>]*>").matcher(html);
        while(m.find()){
            String tag=m.group();
            if("og:image".equalsIgnoreCase(attribute(tag,"property"))||"og:image".equalsIgnoreCase(attribute(tag,"name"))){
                String a=attribute(tag,"content");if(artworkUrl(a))return a;
            }
        }
        return "";
    }
    private static String pageArtwork(String url,Engine.Task task)throws InterruptedException {
        try{return ogArtwork(get(url,task));}catch(InterruptedException ex){throw ex;}catch(Exception ex){return "";}
    }
    static File downloadArtwork(String url,File folder,Engine.Task task)throws Exception{
        if(!artworkUrl(url))return null;
        task.check();
        File f=new File(folder,"cover.img");
        for(int redirect=0;redirect<3;redirect++){
            HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(5000);c.setReadTimeout(7000);
            c.setRequestProperty("User-Agent","LinkDrop/1.2.3");c.setRequestProperty("Accept","image/*");
            try{
                int status=c.getResponseCode();
                if(status>=300&&status<400){
                    String next=c.getHeaderField("Location");
                    if(!artworkUrl(next))return null;url=next;continue;
                }
                if(status!=200)return null;
                try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(f)){
                    byte[] b=new byte[8192];int n,total=0;
                    while((n=in.read(b))!=-1){task.check();total+=n;if(total>3_000_000)throw new IOException("Artwork too large");out.write(b,0,n);}
                }
                android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();bounds.inJustDecodeBounds=true;
                android.graphics.BitmapFactory.decodeFile(f.getPath(),bounds);
                if(bounds.outWidth<=0||bounds.outHeight<=0){f.delete();return null;}
                return f;
            }catch(InterruptedException ex){f.delete();throw ex;}catch(Exception ex){f.delete();return null;}finally{c.disconnect();}
        }
        return null;
    }
    private static final Map<String,String> trackCovers=new LinkedHashMap<String,String>(64,.75f,true){
        protected boolean removeEldestEntry(Map.Entry<String,String> e){return size()>512;}
    };
    private static String knownCover(String url){synchronized(trackCovers){String art=trackCovers.get(url);return art==null?"":art;}}
    private static void rememberCover(String url,String art){if(url.matches("https://open\\.spotify\\.com/track/[A-Za-z0-9]{22}")&&artworkUrl(art))synchronized(trackCovers){trackCovers.put(url,art);}}
    // Only resolve artwork for the exact public track URL. Do not search for a similar title.
    static String previewArtwork(Context ctx,JSONObject track,Engine.Task task)throws Exception{
        String url=track.optString("trackUrl"),art=track.optString("artwork");
        if(artworkUrl(art)&&ArtworkCache.fetch(ctx,art,task)!=null){rememberCover(url,art);return art;}
        if(!url.matches("https://open\\.spotify\\.com/track/[A-Za-z0-9]{22}"))return "";
        art=knownCover(url);
        if(artworkUrl(art)&&ArtworkCache.fetch(ctx,art,task)!=null)return art;
        for(int source=0;source<3;source++){
            task.check();
            try{
                if(source==0)art=entityArtwork(entity(get("https://open.spotify.com/embed"+URI.create(url).getPath(),task)));
                else if(source==1){String html=get(url,task);art=ogArtwork(html);if(art.isEmpty()){JSONObject t=publicTrack(html);if(t!=null)art=t.optString("artwork");}}
                else art=new JSONObject(get("https://open.spotify.com/oembed?url="+enc(url),task)).optString("thumbnail_url");
                if(artworkUrl(art)&&ArtworkCache.fetch(ctx,art,task)!=null){rememberCover(url,art);return art;}
            }catch(InterruptedException ex){throw ex;}catch(Exception ex){
                task.check();if(ex.getMessage()!=null&&ex.getMessage().contains("HTTP 429"))throw ex;
            }
        }
        return "";
    }
    private static File publishCover(Context ctx,String art,File folder,Engine.Task task,java.util.function.Consumer<String> found)throws Exception{
        File file=ArtworkCache.copyForJob(ctx,art,folder,task);
        if(file!=null){task.check();found.accept(art);}
        return file;
    }
    static File cover(Context ctx,JSONObject track,File folder,Engine.Task task,java.util.function.Consumer<String> found)throws Exception{
        LinkedHashSet<String> tried=new LinkedHashSet<>();
        String url=track.optString("trackUrl"),art=track.optString("artwork");
        if(!artworkUrl(art))art=knownCover(url);
        if(artworkUrl(art)){tried.add(art);File f=publishCover(ctx,art,folder,task,found);if(f!=null)return f;}
        if(!url.matches("https://open\\.spotify\\.com/track/[A-Za-z0-9]{22}"))return null;
        try{
            JSONObject e=entity(get("https://open.spotify.com/embed"+URI.create(url).getPath(),task));
            art=entityArtwork(e);
            if(artworkUrl(art)&&tried.add(art)){File f=publishCover(ctx,art,folder,task,found);if(f!=null)return f;}
        }catch(InterruptedException ex){throw ex;}catch(Exception ex){task.check();}
        art=pageArtwork(url,task);
        if(artworkUrl(art)&&tried.add(art)){File f=publishCover(ctx,art,folder,task,found);if(f!=null)return f;}
        // Public API fallback comes after known artwork and both public webpages.
        art=oembedArtwork(url,task);
        if(artworkUrl(art)&&tried.add(art))return publishCover(ctx,art,folder,task,found);
        return null;
    }
    /** Use the known artist and title, then compare candidate metadata. Do not guess if uncertain. */
    static boolean matches(JSONObject t,JSONObject candidate){
        String title=t.optString("title"),artist=t.optString("artist"),ct=candidate.optString("title"),author=candidate.optString("channel",candidate.optString("uploader",""));
        if(!contains(ct,title)||!(contains(ct,artist)||contains(author,artist)))return false;
        for(String word:Arrays.asList("cover","karaoke","reaction","remix","live","slowed","sped up","instrumental"))if(contains(ct,word)&&!contains(title,word))return false;
        long d=t.optLong("duration"),actual=candidate.optLong("duration");return d<=0||actual<=0||Math.abs(d-actual)<=Math.max(8,d/20);
    }
    private static String validIsrc(String raw){
        String value=raw==null?"":raw.replace("-","").trim().toUpperCase(Locale.ROOT);
        return value.matches("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")?value:"";
    }
    private static List<String> recordingQueries(JSONObject t,Engine.Task task)throws Exception{
        String code=validIsrc(t.optString("isrc"));
        if(code.isEmpty()){
            String url=t.optString("trackUrl");
            if(!t.optBoolean("directDetailsChecked")&&url.matches("https://open\\.spotify\\.com/track/[A-Za-z0-9]{22}")){
                try{mergeMissing(t,track(entity(get("https://open.spotify.com/embed"+URI.create(url).getPath(),task))));}
                catch(InterruptedException ex){throw ex;}catch(Exception ex){task.check();}
                code=validIsrc(t.optString("isrc"));
            }
        }
        if(code.isEmpty())return Collections.emptyList();
        rateLimit(false);task.check();
        JSONObject data=new JSONObject(get("https://musicbrainz.org/ws/2/isrc/"+code+"?fmt=json&inc=artist-credits+url-rels",task));
        JSONArray items=data.optJSONArray("recordings");if(items==null)return Collections.emptyList();
        LinkedHashSet<String> verified=new LinkedHashSet<>();
        for(int i=0;i<Math.min(10,items.length());i++){
            JSONObject hit=items.optJSONObject(i);if(hit==null)continue;
            JSONArray credits=hit.optJSONArray("artist-credit");StringBuilder artist=new StringBuilder();
            if(credits!=null)for(int j=0;j<credits.length();j++){
                JSONObject credit=credits.optJSONObject(j);if(credit!=null)artist.append(credit.optString("name")).append(" ");
            }
            if(MatchFallback.score(t.optString("title"),t.optString("artist"),t.optLong("duration"),hit.optString("title"),artist.toString(),hit.optLong("length")/1000)<80)continue;
            String q=(hit.optString("title")+" "+artist.toString()).trim();if(q.length()<=300)verified.add(q);
        }
        return new ArrayList<>(verified);
    }
    private static final java.util.concurrent.Semaphore fallbackSlots=new java.util.concurrent.Semaphore(2,true);
    private static JSONObject search(Context ctx,Engine.Task task,String query)throws Exception{
        for(int attempt=0;;attempt++){
            task.check();
            try{return new JSONObject(Engine.lookup(ctx,task,Arrays.asList("--flat-playlist","--dump-single-json","--skip-download","--",query)));}
            catch(IOException e){
                task.check();
                // Retry only a transient network failure, never authentication, verification or rate limits.
                if(attempt>=1||e.getMessage()==null||!e.getMessage().contains("LD-NETWORK"))throw e;
                for(int delay=0;delay<2000;delay+=250){task.check();Thread.sleep(250);}
            }
        }
    }
    private static final Map<String,String> resolved=new LinkedHashMap<String,String>(16,.75f,true){
        protected boolean removeEldestEntry(Map.Entry<String,String> e){return size()>32;}
    };
    private static String matchKey(JSONObject t){return t.optString("trackUrl")+"|"+t.optString("artist")+"|"+t.optString("title")+"|"+t.optLong("duration");}
    private static final long MATCH_TTL=7L*24*60*60*1000;
    private static final Object diskMatchLock=new Object();
    private static String diskMatch(Context ctx,String key){
        synchronized(diskMatchLock){
            try{
                JSONObject all=new JSONObject(ctx.getSharedPreferences("music-matches",0).getString("v1","{}"));
                JSONObject hit=all.optJSONObject(key);
                if(hit!=null&&System.currentTimeMillis()-hit.optLong("time")>=0&&System.currentTimeMillis()-hit.optLong("time")<MATCH_TTL){
                    String url=hit.optString("url");if(url.matches("https://www\\.youtube\\.com/watch\\?v=[A-Za-z0-9_-]{11}"))return url;
                }
            }catch(Exception ignored){}
            return null;
        }
    }
    static void rememberDownloaded(Context ctx,JSONObject t,String url){
        if(t==null||!url.matches("https://www\\.youtube\\.com/watch\\?v=[A-Za-z0-9_-]{11}"))return;
        synchronized(diskMatchLock){
            try{
                android.content.SharedPreferences prefs=ctx.getSharedPreferences("music-matches",0);
                JSONObject all=new JSONObject(prefs.getString("v1","{}"));
                all.put(matchKey(t),Video.obj("url",url,"time",System.currentTimeMillis()));
                while(all.length()>128){String oldest=null;long time=Long.MAX_VALUE;Iterator<String> keys=all.keys();while(keys.hasNext()){String k=keys.next();JSONObject h=all.optJSONObject(k);long at=h==null?0:h.optLong("time");if(at<time){time=at;oldest=k;}}if(oldest==null)break;all.remove(oldest);}
                prefs.edit().putString("v1",all.toString()).apply();
            }catch(Exception ignored){}
        }
    }
    static void forgetMatch(Context ctx,JSONObject t){
        if(t==null)return;String key=matchKey(t);
        synchronized(resolved){resolved.remove(key);}
        synchronized(diskMatchLock){
            try{android.content.SharedPreferences prefs=ctx.getSharedPreferences("music-matches",0);JSONObject all=new JSONObject(prefs.getString("v1","{}"));all.remove(key);prefs.edit().putString("v1",all.toString()).apply();}catch(Exception ignored){}
        }
    }
    static final class MatchMiss extends IOException{
        final JSONArray candidates;
        MatchMiss(JSONArray candidates){super("No confident audio match. Review suggested recordings or retry. (LD-MATCH)");this.candidates=candidates;}
    }
    static String resolve(Context ctx,Engine.Task task,JSONObject t)throws Exception{return resolve(ctx,task,t,()->{});}
    static String resolve(Context ctx,Engine.Task task,JSONObject t,Runnable onFallback)throws Exception{
        enrich(t,task);String artist=t.getString("artist"),title=t.getString("title");
        String cacheKey=matchKey(t);
        String persisted=diskMatch(ctx,cacheKey);if(persisted!=null)return persisted;
        synchronized(resolved){String saved=resolved.get(cacheKey);if(saved!=null)return saved;}
        JSONObject search=search(ctx,task,"ytsearch5:"+artist+" "+title+" official audio");
        JSONArray entries=search.optJSONArray("entries");if(entries!=null)for(int i=0;i<entries.length();i++){
            JSONObject c=entries.optJSONObject(i);if(c!=null&&matches(t,c)&&c.optString("id").matches("[A-Za-z0-9_-]{11}")){
                String url="https://www.youtube.com/watch?v="+c.getString("id");synchronized(resolved){resolved.put(cacheKey,url);}return url;
            }
        }
        onFallback.run();
        while(!fallbackSlots.tryAcquire(250,java.util.concurrent.TimeUnit.MILLISECONDS))task.check();
        try{
            task.check();
            // Independent public music catalogue first, before spending more generic search requests.
            try{
                String musicMatch=MusicCatalogue.match(ctx,task,t);
                if(musicMatch!=null){synchronized(resolved){resolved.put(cacheKey,musicMatch);}return musicMatch;}
            }catch(IOException ex){
                task.check();
                String reason=ex.getMessage();
                if(RequestGate.requiresUserRetry(reason)||(reason!=null&&reason.contains("(LD-ACCESS)")))throw ex;
                // A transient catalogue outage is not a match; the original generic fallback remains available.
            }
            Map<String,JSONObject> candidates=new LinkedHashMap<>();
            LinkedHashSet<String> queries=new LinkedHashSet<>(MatchFallback.queries(title,artist,t.optString("album")));
            try{queries.addAll(recordingQueries(t,task));}catch(InterruptedException ex){throw ex;}catch(Exception ex){task.check();}
            int queryCount=0;
            for(String query:queries){if(++queryCount>4)break;
                task.check();
                JSONArray hits=search(ctx,task,"ytsearch8:"+query).optJSONArray("entries");
                if(hits==null)continue;
                for(int i=0;i<hits.length();i++){
                    JSONObject c=hits.optJSONObject(i);
                    if(c!=null&&c.optString("id").matches("[A-Za-z0-9_-]{11}"))candidates.putIfAbsent(c.optString("id"),c);
                }
            }
            JSONObject best=null;int bestScore=-1;
            Map<String,Integer> scores=new HashMap<>();
            for(JSONObject c:candidates.values()){
                int score=MatchFallback.score(title,artist,t.optLong("duration"),c.optString("title"),
                    c.optString("channel")+" "+c.optString("uploader"),c.optLong("duration"));
                scores.put(c.optString("id"),score);
                if(score>bestScore){best=c;bestScore=score;}
            }
            if(best!=null&&bestScore>=80){
                boolean ambiguous=false;
                for(JSONObject c:candidates.values()){
                    if(c==best||scores.get(c.optString("id"))<bestScore-4)continue;
                    if(!MatchFallback.sameRecording(best.optString("title"),c.optString("title"),artist,best.optLong("duration"),c.optLong("duration"))){ambiguous=true;break;}
                }
                if(!ambiguous){
                    String url="https://www.youtube.com/watch?v="+best.getString("id");
                    synchronized(resolved){resolved.put(cacheKey,url);}return url;
                }
            }
            JSONArray suggestions=new JSONArray();
            ArrayList<JSONObject> ranked=new ArrayList<>(candidates.values());
            ranked.sort((x,y)->Integer.compare(scores.getOrDefault(y.optString("id"),-1),scores.getOrDefault(x.optString("id"),-1)));
            for(JSONObject c:ranked){
                if(suggestions.length()>=8)break;
                if(c.optString("title").isEmpty())continue;
                suggestions.put(Video.obj("id",c.optString("id"),"title",c.optString("title"),"artist",c.optString("channel",c.optString("uploader")),"duration",c.optLong("duration")));
            }
            throw new MatchMiss(suggestions);
        }finally{fallbackSlots.release();}
    }
}
