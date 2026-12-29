package app.linkdrop;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.FrameLayout;
import android.widget.Toast;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    private WebView web;
    private StatusSaver statusSaver;
    private final ExecutorService statusPool=Executors.newSingleThreadExecutor();
    private boolean ready,openedDownloads;
    private String openedJob;
    private String incoming,lookupUrl;
    private volatile JSONObject media;
    private Engine.Task lookup;
    private Engine.Task catalogueTask;
    private int catalogueGeneration;
    private int catalogueResultRequest=-1;
    private JSONArray catalogueResults=new JSONArray();
    private final ExecutorService pool=Executors.newFixedThreadPool(3);
    private final ExecutorService playlistArtwork=Executors.newSingleThreadExecutor();
    private int generation;
    private volatile JSONObject offeredUpdate;
    private final java.util.Set<String> repairing=java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private boolean updateChecking,updateOnOpen,updateDownloading;
    private java.util.concurrent.atomic.AtomicBoolean updateCancel;
    private boolean openedUpdates;
    private final ExecutorService updatePool=Executors.newSingleThreadExecutor();
    // UI-thread-only cache of display choices, never signed media URLs.
    private static final long CACHE_TTL_MS=120_000L;
    private static final int CACHE_LIMIT=24;
    private static final class Cached {
        final JSONObject value;
        final long created=SystemClock.elapsedRealtime();
        Cached(JSONObject value){this.value=value;}
    }
    private final LinkedHashMap<String,Cached> recent=new LinkedHashMap<>(16,0.75f,true);
    private JSONObject cached(String url){
        Cached hit=recent.get(url);
        if(hit==null)return null;
        if(SystemClock.elapsedRealtime()-hit.created>=CACHE_TTL_MS){recent.remove(url);return null;}
        return hit.value;
    }
    private void remember(String url,JSONObject value){
        recent.put(url,new Cached(value));
        while(recent.size()>CACHE_LIMIT)recent.remove(recent.keySet().iterator().next());
    }
    private static final String ORIGIN="https://linkdrop.invalid/";
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        statusSaver=new StatusSaver(this);
        Transfers.init(getApplicationContext());
        Context app=getApplicationContext();
        // Setup is synchronized; an immediate lookup safely waits for the same setup.
        pool.submit(()->{try{Engine.warmUp(app);}catch(Exception ignored){/* Lookup reports setup errors. */}});
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(248,249,245));
        web=new WebView(this);
        root.addView(web,new FrameLayout.LayoutParams(-1,-1));
        if(Build.VERSION.SDK_INT>=30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v,insets) -> {
                android.graphics.Insets i=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                v.setPadding(i.left,i.top,i.right,i.bottom); return insets;
            });
        }
        setContentView(root);
        WebSettings s=web.getSettings();
        s.setJavaScriptEnabled(true); s.setAllowFileAccess(false); s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setBackgroundColor(Color.rgb(248,249,245));
        web.addJavascriptInterface(new Bridge(),"Mobile");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r) {
                String url=r.getUrl().toString();
                if(url.startsWith(ORIGIN)) {
                    String name=url.substring(ORIGIN.length());
                    if (name.isEmpty()) name="index.html";
                    if(!r.isForMainFrame()&&name.matches("status-thumb/[a-f0-9]{64}\\.jpg")){WebResourceResponse thumb=statusSaver.thumbnail(name.substring(13,name.length()-4));return thumb==null?denied():thumb;}
                    if(!r.isForMainFrame()&&name.matches("social-thumb/[a-f0-9]{64}")){WebResourceResponse thumb=Social.thumbnail(name.substring(13));return thumb==null?denied():thumb;}
                    String type;
                    if(!r.isForMainFrame()&&name.matches("(?:brands/(?:youtube|spotify|instagram|x|whatsapp|linkdrop)|status-guide/step-0[1-4])\\.png")){
                        try{return new WebResourceResponse("image/png",null,getAssets().open(name));}catch(IOException e){return denied();}
                    }
                    switch(name) {
                        case "index.html":type="text/html";break;
                        case "style.css":type="text/css";break;
                        case "app.js":case "status.js":case "social.js":type="text/javascript";break;
                        case "dm-sans.ttf":type="font/ttf";break;
                        default:return denied();
                    }
                    try{return new WebResourceResponse(type,name.endsWith("ttf")?null:"utf-8",getAssets().open(name));}
                    catch(IOException ignored){return denied();}
                }
                if(!r.isForMainFrame()&&Music.artworkUrl(url)){
                    try{File image=ArtworkCache.fetch(getApplicationContext(),url,new Engine.Task());if(image!=null){
                        android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();bounds.inJustDecodeBounds=true;android.graphics.BitmapFactory.decodeFile(image.getPath(),bounds);
                        return new WebResourceResponse(bounds.outMimeType==null?"image/jpeg":bounds.outMimeType,null,new FileInputStream(image));
                    }}catch(Exception ignored){}
                    return denied();
                }
                if (!r.isForMainFrame() && url.matches("https://i\\.ytimg\\.com/vi/[A-Za-z0-9_-]{11}/mqdefault\\.jpg")) return null;
                return denied();
            }
            private WebResourceResponse denied(){return new WebResourceResponse("text/plain","utf-8",new ByteArrayInputStream(new byte[0]));}
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
        });
        if(state==null) accept(getIntent());
        else {incoming=state.getString("url");openedDownloads=state.getBoolean("downloads");openedUpdates=state.getBoolean("updates");}
        UpdateManager.schedule(this);
        web.loadUrl(ORIGIN);
    }
    private void js(String call){ if (ready && !isDestroyed()) web.evaluateJavascript(call,null); }
    private void message(String text){js("notice("+JSONObject.quote(text)+")");}
    private void accept(Intent intent) {
        if(intent==null)return;
        if(Intent.ACTION_SEND.equals(intent.getAction())) {
            CharSequence text=intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if(text==null && intent.getClipData()!=null && intent.getClipData().getItemCount()>0)
                text=intent.getClipData().getItemAt(0).getText();
            incoming=text==null?"":text.toString(); openedDownloads=false;openedUpdates=false;
        } else if ("app.linkdrop.DOWNLOADS".equals(intent.getAction())) {openedDownloads=true;openedUpdates=false;openedJob=intent.getStringExtra("jobId");}
        else if(UpdateManager.ACTION.equals(intent.getAction())){openedDownloads=false;openedUpdates=true;updateOnOpen=true;if(ready){updateOnOpen=false;js("openUpdates()");restoreUpdate(false);checkUpdates(true);}}
        dispatch();
    }
    private void dispatch() {
        if(!ready)return;
        if(incoming!=null) {
            String value=incoming; incoming=null;
            String url=inputLink(value);
            js("incoming("+JSONObject.quote(url==null?"":url)+")");
        } else if(openedUpdates){js("openUpdates()");}else if(openedDownloads){js("page('library')");if(openedJob!=null){js("openJob("+JSONObject.quote(openedJob)+")");openedJob=null;}}
    }
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);accept(i);}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putString("url",lookupUrl);b.putBoolean("downloads",openedDownloads);b.putBoolean("updates",openedUpdates);}
    private static String inputLink(String text){
        String mediaUrl=Video.url(text);
        if(mediaUrl!=null)return mediaUrl;
        java.net.URI direct=DirectDownload.sharedLink(text);
        return direct==null?null:direct.toASCIIString();
    }
    private void inspect(String input) {
        int seq=++generation;
        if(lookup!=null) lookup.cancel();
        lookup=new Engine.Task(); Engine.Task job=lookup;
        media=null; lookupUrl=Video.url(input);
        String url=lookupUrl;
        if(url==null){
            java.net.URI direct=DirectDownload.link(input);
            if(direct==null){js("lookupError('Enter a supported media link or a public HTTP(S) file link.')");return;}
            lookupUrl=direct.toASCIIString();
            js("showDirectFile("+JSONObject.quote(DirectDownload.name(direct))+","+JSONObject.quote(direct.getHost())+","+("http".equalsIgnoreCase(direct.getScheme()))+")");
            return;
        }
        JSONObject hit=cached(url);
        if(hit!=null){presentMedia(seq,url,hit,job);return;}
        if(!Music.isMusic(url)&&!SocialUrl.supported(url))js("previewThumbnail("+JSONObject.quote("https://i.ytimg.com/vi/"+url.substring(url.length()-11)+"/mqdefault.jpg")+")");
        pool.submit(() -> {
            try {
                JSONObject result;
                if(Music.isMusic(url))result=Music.inspect(url,job);
                else if(SocialUrl.supported(url))result=Social.inspect(getApplicationContext(),job,url);
                else {String raw=Engine.lookup(getApplicationContext(),job,Arrays.asList("--dump-single-json","--skip-download","--",url));result=Video.choices(new JSONObject(raw),url);Engine.rememberInfo(url,raw);}
                runOnUiThread(()->{if(seq==generation)presentMedia(seq,url,result,job);});
            } catch(Exception e) {
                String text=e.getMessage()==null?"Couldn’t read this video. Try again.":e.getMessage();
                runOnUiThread(()->{if(seq==generation)js("lookupError("+JSONObject.quote(text)+")");});
            }
        });
    }
    private void presentMedia(int seq,String url,JSONObject result,Engine.Task task){
        remember(url,result);media=result;js("showMedia("+result+")");
        if(!Music.isMusic(url)||url.contains("/track/"))return;
        JSONArray options=result.optJSONArray("audio");if(options==null)return;
        // Snapshot track data on the UI thread; never mutate the displayed JSON from a worker.
        final LinkedHashMap<Integer,JSONObject> missing=new LinkedHashMap<>();
        for(int i=0;i<options.length();i++){
            JSONObject option=options.optJSONObject(i),track=option==null?null:option.optJSONObject("track");
            if(track==null||Music.artworkUrl(track.optString("artwork")))continue;
            if(!track.optString("trackUrl").matches("https://open\\.spotify\\.com/track/[A-Za-z0-9]{22}"))continue;
            try{missing.put(i,new JSONObject(track.toString()));}catch(JSONException ignored){}
        }
        if(missing.isEmpty())return;
        playlistArtwork.submit(()->{
            for(Map.Entry<Integer,JSONObject> entry:missing.entrySet()){
                try{
                    task.check();
                    String art=Music.previewArtwork(getApplicationContext(),entry.getValue(),task);
                    task.check();
                    if(!art.isEmpty()){
                        int index=entry.getKey();String trackUrl=entry.getValue().optString("trackUrl");
                        runOnUiThread(()->{
                            if(seq!=generation||media!=result||isDestroyed())return;
                            JSONObject option=options.optJSONObject(index),track=option==null?null:option.optJSONObject("track");
                            if(track==null||!trackUrl.equals(track.optString("trackUrl")))return;
                            try{track.put("artwork",art);js("playlistArtworkReady("+JSONObject.quote(url)+","+index+","+JSONObject.quote(trackUrl)+","+JSONObject.quote(art)+")");}catch(JSONException ignored){}
                        });
                    }
                    Thread.sleep(350);
                }catch(InterruptedException ex){return;}catch(Exception ex){
                    if(ex.getMessage()!=null&&ex.getMessage().contains("HTTP 429"))return;
                    try{task.check();Thread.sleep(350);}catch(InterruptedException stopped){return;}
                }
            }
        });
    }
    private void startTransfers(String cancelId) {
        transferAction(cancelId==null?null:"cancel",cancelId);
    }
    private void transferAction(String action,String id){
        Intent intent=new Intent(this,TransferService.class);
        if(action!=null)intent.setAction(action).putExtra("id",id);
        startForegroundService(intent);
    }
    private JSONObject musicOption(JSONObject option,String quality,JSONObject extras)throws JSONException {
        if(!AudioQuality.valid(quality))throw new IllegalArgumentException("Invalid audio quality");
        JSONObject result=new JSONObject(option.toString());
        result.put("extras",extras);result.put("quality",quality);result.put("selector",AudioQuality.selector(quality));result.put("label",AudioQuality.label(quality));return result;
    }
    private void enqueue(String group,int index,String quality,String extrasJson) {
        try {
            if(media==null||!(group.equals("audio")||group.equals("video")))return;
            JSONObject option=media.getJSONArray(group).getJSONObject(index);
            JSONObject extras=new JSONObject(extrasJson);int added=0,requested=1;
            if("batch".equals(option.optString("mode"))){
                JSONArray all=media.getJSONArray("audio");
                List<JSONObject> batch=new ArrayList<>();
                for(int i=0;i<all.length();i++){JSONObject o=all.getJSONObject(i);if("music".equals(o.optString("mode")))batch.add(musicOption(o,quality,extras));}
                requested=batch.size();added=Transfers.addBatch(this,media,batch);
                if(media.optString("url").startsWith("https://open.spotify.com/playlist/"))PlaylistSync.remember(this,media.optString("url"),media.optString("title"),quality,extras);
            } else {
                JSONObject chosen="music".equals(option.optString("mode"))?musicOption(option,quality,extras):new JSONObject(option.toString());
                if(SocialUrl.supported(media.optString("url"))){chosen.put("platform",SocialUrl.platform(media.optString("url")));chosen.put("caption",extras.optBoolean("socialCaption")?media.optString("description"):"");}
                added=Transfers.addBatch(this,media,java.util.Collections.singletonList(chosen));
            }
            startTransfers(null);
            js("enqueued("+added+","+(requested-added)+")");
            if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED &&
                !getPreferences(0).getBoolean("askedNotifications",false)) {
                getPreferences(0).edit().putBoolean("askedNotifications",true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},17);
            }
        } catch(Exception e){message("Couldn’t queue that format. Look up the link again.");}
    }
    private void openFile(String id) {
        JSONObject j=Transfers.get(id);
        if(j==null||!j.optString("state").equals("done"))return;
        Uri uri=Uri.parse(j.optString("uri"));
        try {
            try(android.os.ParcelFileDescriptor fd=getContentResolver().openFileDescriptor(uri,"r")) {
                if(fd==null) throw new FileNotFoundException();
            }
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri,getContentResolver().getType(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch(ActivityNotFoundException e){message("No player is available for this format. The file is in Downloads/Linkdrop.");}
        catch(Exception e){Transfers.state(this,id,"failed","The saved file was moved or removed. Download it again.");js("refreshJobs()");}
    }
    private void restoreUpdate(boolean automatic){
        if(updateDownloading||updateChecking)return;
        JSONObject item=UpdateManager.cachedOffer(this);if(item!=null){offeredUpdate=item;js("showUpdate("+item+","+automatic+","+UpdateManager.readyFor(this,item)+")");}
    }
    @Override protected void onResume(){super.onResume();if(ready){js("if(window.statusOnResume)statusOnResume()");restoreUpdate(UpdateManager.prefs(this).getBoolean("autoUpdate",true));checkUpdates(false);}}
    private void checkUpdates(boolean manual){
        if(UpdateManager.isPreview(this)){if(manual)js("updateFailed(\'Preview builds are updated manually from GitHub Actions.\')");return;}
        if(updateDownloading)return;
        if(updateChecking){if(manual)js("updateChecking()");return;}
        if(!manual){
            if(!UpdateManager.prefs(this).getBoolean("autoUpdate",true))return;
            long elapsed=System.currentTimeMillis()-UpdateManager.prefs(this).getLong("lastUpdateCheck",0);
            if(elapsed>=0&&elapsed<6*60*60*1000L)return;
        }
        updateChecking=true;js("updateChecking()");
        updatePool.submit(()->{
            try{JSONObject result=UpdateManager.check(this);offeredUpdate=result;UpdateManager.cacheOffer(this,result);
                UpdateManager.prefs(this).edit().putLong("lastUpdateCheck",System.currentTimeMillis()).apply();
                runOnUiThread(()->{updateChecking=false;if(result!=null){js("showUpdate("+result+","+(!manual)+","+UpdateManager.readyFor(this,result)+")");if(!manual)UpdateManager.notifyAvailable(this,result);}else js("noUpdate()");});
            }catch(Exception ex){runOnUiThread(()->{updateChecking=false;String reason=ex.getMessage();if(reason==null||reason.contains("https://")||reason.length()>180)reason="Connection or release verification failed";js("updateFailed("+JSONObject.quote("Update check failed: "+reason)+")");});}
        });
    }
    private void scanStatuses(){
        if(statusSaver.tree()==null){js("statusPermission()");return;}
        statusPool.submit(()->{try{JSONArray list=statusSaver.scan();runOnUiThread(()->js("statusResults("+list+")"));}catch(Exception e){runOnUiThread(()->js("statusError('Could not read statuses. Check folder access or refresh.')"));}});
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==StatusSaver.PICK){
            if(resultCode==RESULT_OK&&statusSaver.accept(data))scanStatuses();
            else js("statusError('Choose WhatsApp / Media or its .Statuses folder to continue.')");
        }
    }
    public class Bridge {
        @JavascriptInterface public boolean statusGuideSeen(){return statusSaver.guideSeen();}
        @JavascriptInterface public boolean statusHasAccess(){return statusSaver.tree()!=null;}
        @JavascriptInterface public void statusFinishGuide(){statusSaver.finishGuide();}
        @JavascriptInterface public void statusPick(){runOnUiThread(()->{try{statusSaver.pick();}catch(Exception e){message("Could not open folder picker.");}});}
        @JavascriptInterface public void socialDownload(int index,String quality,boolean caption){runOnUiThread(()->{
            try{JSONObject post=media;if(post==null||!post.has("socialItems"))return;JSONArray all=post.getJSONArray("socialItems");List<JSONObject> opts=new ArrayList<>();
                if(index==-1){for(int n=0;n<all.length();n++)opts.add(Social.option(post,n,"original",caption));}else opts.add(Social.option(post,index,quality,caption));
                Transfers.addBatch(MainActivity.this,post,opts);startTransfers(null);js("socialQueued()");
            }catch(Exception e){message("Could not queue media. Look up the post again.");}
        });}
        @JavascriptInterface public void statusScan(){runOnUiThread(()->scanStatuses());}
        @JavascriptInterface public void statusOpenWhatsApp(){runOnUiThread(()->{try{statusSaver.openWhatsApp();}catch(Exception e){message("WhatsApp could not be opened.");}});}
        @JavascriptInterface public void statusPreview(String id){runOnUiThread(()->{try{statusSaver.preview(id);}catch(Exception e){message("Preview unavailable. Try refreshing.");}});}
        @JavascriptInterface public void statusSave(String raw){statusPool.submit(()->{try{JSONArray ids=new JSONArray(raw);int ok=0,failed=0;for(int n=0;n<Math.min(ids.length(),500);n++){try{statusSaver.save(ids.getString(n));ok++;}catch(Exception e){failed++;}}final int done=ok,bad=failed;runOnUiThread(()->{js("statusSaved("+done+","+bad+")");scanStatuses();});}catch(Exception e){runOnUiThread(()->js("statusSaved(0,1)"));}});}

        @JavascriptInterface public void ready(){runOnUiThread(()->{ready=true;dispatch();if(Transfers.hasQueued())startTransfers(null);if(updateOnOpen){updateOnOpen=false;js("openUpdates()");restoreUpdate(false);checkUpdates(true);}else{restoreUpdate(UpdateManager.prefs(MainActivity.this).getBoolean("autoUpdate",true));checkUpdates(false);}});}
        @JavascriptInterface public void tab(String tab){runOnUiThread(()->{openedDownloads="library".equals(tab);openedUpdates="updates".equals(tab);});}
        @JavascriptInterface public void searchMusic(String query,String kind,int request){runOnUiThread(()->{
            if(query==null||query.trim().isEmpty()||query.length()>300||!MusicCatalogue.validKind(kind))return;
            int seq=++catalogueGeneration;catalogueResultRequest=-1;catalogueResults=new JSONArray();
            if(catalogueTask!=null)catalogueTask.cancel();
            Engine.Task job=new Engine.Task();catalogueTask=job;
            pool.submit(()->{
                try{JSONArray items=MusicCatalogue.search(getApplicationContext(),job,query,kind);
                    runOnUiThread(()->{
                        if(seq!=catalogueGeneration)return;
                        catalogueResultRequest=request;catalogueResults=items;
                        for(int start=0;start<items.length()||start==0;start+=40){
                            JSONArray page=new JSONArray();int end=Math.min(start+40,items.length());
                            for(int index=start;index<end;index++)page.put(items.opt(index));
                            js("musicSearchPart("+request+","+page+","+(end==items.length())+")");
                        }
                    });
                }catch(Exception ex){String reason=ex.getMessage()==null?"Music search unavailable.":ex.getMessage();
                    runOnUiThread(()->{if(seq==catalogueGeneration)js("musicSearchError("+request+","+JSONObject.quote(reason)+")");});
                }
            });
        });}
        @JavascriptInterface public void cancelMusicSearch(){runOnUiThread(()->{catalogueGeneration++;catalogueResultRequest=-1;catalogueResults=new JSONArray();if(catalogueTask!=null)catalogueTask.cancel();});}
        @JavascriptInterface public void downloadCatalogue(int request,String raw,String quality,String extrasRaw){runOnUiThread(()->{
            try{
                if(request!=catalogueResultRequest||raw==null||raw.length()>32L*catalogueResults.length()+2||extrasRaw==null||extrasRaw.length()>1000||!AudioQuality.valid(quality))throw new IllegalArgumentException();
                JSONArray ids=new JSONArray(raw);JSONObject supplied=new JSONObject(extrasRaw),extras=new JSONObject();
                for(String k:Arrays.asList("cover","lyrics","lrc","txt","jpg"))extras.put(k,supplied.optBoolean(k,false));
                if(ids.length()<1||ids.length()>catalogueResults.length())throw new IllegalArgumentException();
                Map<String,JSONObject> found=new HashMap<>();
                for(int i=0;i<catalogueResults.length();i++){JSONObject hit=catalogueResults.optJSONObject(i);if(hit!=null&&Arrays.asList("song","video").contains(hit.optString("kind")))found.put(hit.optString("id"),hit);}
                List<JSONObject> batch=new ArrayList<>();Set<String> unique=new HashSet<>();
                for(int i=0;i<ids.length();i++){
                    String id=ids.getString(i);if(!id.matches("[A-Za-z0-9_-]{11}")||!unique.add(id)||!found.containsKey(id))throw new IllegalArgumentException();
                    JSONObject hit=found.get(id);String url="https://www.youtube.com/watch?v="+id;
                    JSONObject track=Video.obj("title",hit.getString("title"),"artist",hit.getString("artist"),"duration",hit.optLong("duration"),"album",hit.optString("album"),"trackUrl",url,"artwork","");
                    JSONObject option=Video.obj("mode","music","manualSource",url,"catalogueSource",url,"itemThumbnail","https://i.ytimg.com/vi/"+id+"/mqdefault.jpg","track",track,"detail",hit.optString("artist"),"ext","","bytes",0);
                    batch.add(musicOption(option,quality,extras));
                }
                int added=Transfers.addBatch(MainActivity.this,Video.obj("url",batch.get(0).getString("catalogueSource"),"title","Explore Music"),batch);
                if(added>0)startTransfers(null);
                js("catalogueQueued("+added+","+(batch.size()-added)+")");
            }catch(Exception ex){js("catalogueQueueError("+JSONObject.quote("Could not queue selected tracks. Refresh the collection and try again.")+")");}
        });}
        @JavascriptInterface public void inspect(String value){runOnUiThread(()->MainActivity.this.inspect(value));}
        @JavascriptInterface public void clear(){runOnUiThread(()->{generation++;if(lookup!=null)lookup.cancel();media=null;lookupUrl=null;});}
        @JavascriptInterface public void paste(){runOnUiThread(()->{
            ClipboardManager cb=getSystemService(ClipboardManager.class);
            ClipData c=cb.getPrimaryClip();
            if(c!=null && c.getItemCount()>0) {
                CharSequence t=c.getItemAt(0).getText();
                String u=inputLink(t==null?null:t.toString());
                if(u!=null){js("incoming("+JSONObject.quote(u)+")"); return;}
            }
            message("Copy a media or direct file link first.");
        });}
        @JavascriptInterface public void downloadDirect(String checksum,int limit,boolean wifi,long when){runOnUiThread(()->{
            java.net.URI uri=media==null?DirectDownload.link(lookupUrl):null;
            if(uri==null){js("directQueueError('Check the direct link and try again.')");return;}
            String hash=checksum==null?"":checksum.trim().toLowerCase(Locale.ROOT);
            if(!hash.isEmpty()&&!hash.matches("[0-9a-f]{64}")){js("directQueueError('Enter a 64-character SHA-256 or leave it blank.')");return;}
            if(limit!=0&&limit!=256&&limit!=1024&&limit!=4096){js("directQueueError('Choose a valid speed limit.')");return;}
            try{
                JSONObject option=Video.obj("mode","direct","label","Original file","sha256",hash,"limitKib",limit,"wifi",wifi,"notBefore",Math.max(0,when));
                JSONObject entry=Video.obj("url",uri.toASCIIString(),"title",DirectDownload.name(uri),"channel",uri.getHost());
                JSONObject job=Transfers.add(MainActivity.this,entry,option);
                if("queued".equals(job.optString("state")) &&
                    !(wifi && when<=System.currentTimeMillis() && DownloadReadyJob.immediateWifi(MainActivity.this)))startTransfers(null);
                js("directQueued("+JSONObject.quote(job.optString("id"))+")");
            }catch(Exception ex){js("directQueueError('Could not queue this file. Try again.')");}
        });}
        @JavascriptInterface public void bulkDirect(String links,boolean wifi,long when){pool.submit(()->{
            List<java.net.URI> urls=new ArrayList<>();
            try(java.io.BufferedReader reader=new java.io.BufferedReader(new java.io.StringReader(links==null?"":links))){
                int number=0;
                for(String line;(line=reader.readLine())!=null;){
                    number++;
                    line=line.trim();
                    if(line.isEmpty())continue;
                    java.net.URI uri=DirectDownload.link(line);
                    if(uri==null){
                        String error="Line "+number+" needs a direct public HTTP(S) file URL.";
                        runOnUiThread(()->js("bulkDirectError("+JSONObject.quote(error)+")"));
                        return;
                    }
                    urls.add(uri);
                }
                if(urls.isEmpty()){runOnUiThread(()->js("bulkDirectError('Enter at least one direct file URL.')"));return;}
                int added=Transfers.addDirectBatch(MainActivity.this,urls,wifi,Math.max(0,when));
                runOnUiThread(()->{
                    try{if(added>0)startTransfers(null);}
                    catch(RuntimeException ex){message("Files queued. Reopen LinkDrop to start them.");}
                    js("bulkDirectQueued("+added+","+(urls.size()-added)+")");
                });
            }catch(Exception ex){runOnUiThread(()->js("bulkDirectError('Could not queue these files. Try again.')"));}
        });}
        @JavascriptInterface public void prioritizeDirect(String id,boolean priority){runOnUiThread(()->{
            if(Transfers.prioritizeDirect(MainActivity.this,id,priority))js("refreshJobs()");
        });}
        @JavascriptInterface public void pauseDirect(String id){runOnUiThread(()->{
            if(DirectDownload.isJob(Transfers.get(id)))transferAction("pause",id);
        });}
        @JavascriptInterface public void resumeDirect(String id){runOnUiThread(()->{
            if(Transfers.resumeDirect(MainActivity.this,id))startTransfers(null);
        });}
        @JavascriptInterface public void download(String group,int index,String quality,String extras){runOnUiThread(()->enqueue(group,index,quality,extras));}
        @JavascriptInterface public String updateSettings(){
            try{return Video.obj("version",UpdateManager.version(MainActivity.this),"auto",UpdateManager.prefs(MainActivity.this).getBoolean("autoUpdate",true),"notify",UpdateManager.prefs(MainActivity.this).getBoolean("updateNotify",true),"wifi",UpdateManager.prefs(MainActivity.this).getBoolean("wifiOnly",false),"channel",UpdateManager.prefs(MainActivity.this).getString("channel","stable"),"popupSeen",UpdateManager.prefs(MainActivity.this).getLong("popupSeen",0)).toString();}catch(Exception e){return "{}";}
        }
        @JavascriptInterface public void setUpdateSettings(String raw){runOnUiThread(()->{try{JSONObject j=new JSONObject(raw);String channel=j.optString("channel").equals("beta")?"beta":"stable";boolean changed=!channel.equals(UpdateManager.prefs(MainActivity.this).getString("channel","stable"));if(changed&&(updateDownloading||updateChecking))return;UpdateManager.prefs(MainActivity.this).edit().putBoolean("autoUpdate",j.optBoolean("auto",true)).putBoolean("updateNotify",j.optBoolean("notify",true)).putBoolean("wifiOnly",j.optBoolean("wifi")).putString("channel",channel).apply();if(changed){offeredUpdate=null;UpdateManager.cacheOffer(MainActivity.this,null);}UpdateManager.schedule(MainActivity.this);}catch(Exception ignored){}});}
        @JavascriptInterface public void markUpdatePopup(long code){runOnUiThread(()->{JSONObject item=offeredUpdate;if(item!=null&&item.optLong("versionCode")==code)UpdateManager.prefs(MainActivity.this).edit().putLong("popupSeen",Math.max(code,UpdateManager.prefs(MainActivity.this).getLong("popupSeen",0))).apply();});}
        @JavascriptInterface public void openReleases(){runOnUiThread(()->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/Aniket-Man/Linkdrop-/releases")));}catch(ActivityNotFoundException e){message("No browser available");}});}
        @JavascriptInterface public void cancelUpdate(){runOnUiThread(()->{if(updateCancel!=null)updateCancel.set(true);});}
        @JavascriptInterface public void checkUpdate(){runOnUiThread(()->checkUpdates(true));}
        @JavascriptInterface public void downloadUpdate(){runOnUiThread(()->{
            JSONObject item=offeredUpdate;if(item==null||updateDownloading||UpdateManager.busy()){js("updateDownloadFailed('Update not available or already downloading.')");return;}
            updateDownloading=true;java.util.concurrent.atomic.AtomicBoolean cancel=new java.util.concurrent.atomic.AtomicBoolean();updateCancel=cancel;
            updatePool.submit(()->{try{UpdateManager.download(MainActivity.this,item,(bytes,total)->runOnUiThread(()->js("updateProgress("+bytes+","+total+")")),cancel,()->runOnUiThread(()->js("updateVerifying()")));runOnUiThread(()->js("updateReady()"));}
                catch(Exception ex){boolean paused=cancel.get();String reason=paused?"Download paused. You can resume it.":ex.getMessage()==null?"Update download failed. Retry.":ex.getMessage();runOnUiThread(()->js("updateDownloadFailed("+JSONObject.quote(reason)+","+paused+")"));}
                finally{runOnUiThread(()->{updateDownloading=false;updateCancel=null;});}});
        });}
        @JavascriptInterface public void installUpdate(){runOnUiThread(()->{try{UpdateManager.install(MainActivity.this);}catch(Exception ex){message(ex.getMessage());}});}
        @JavascriptInterface public String getVideoTransport(){return getSharedPreferences("settings",0).getString("videoTransport","gateway");}
        @JavascriptInterface public boolean supportsCronet(){return Engine.supportsCronet();}
        @JavascriptInterface public boolean supportsTlsAria(){return Engine.hasTlsAria(getApplicationContext());}
        @JavascriptInterface public void setVideoTransport(String value){if(Arrays.asList("gateway","tls","cronet").contains(value))getSharedPreferences("settings",0).edit().putString("videoTransport",value).apply();}
        @JavascriptInterface public boolean getFastMetered(){return getSharedPreferences("settings",0).getBoolean("fastMetered",false);}
        @JavascriptInterface public void setFastMetered(boolean value){getSharedPreferences("settings",0).edit().putBoolean("fastMetered",value).apply();}
        @JavascriptInterface public int getParallel(){return getSharedPreferences("settings",0).getInt("parallel",5);}
        @JavascriptInterface public void setParallel(int n){if(n==1||n==2||n==3||n==5){getSharedPreferences("settings",0).edit().putInt("parallel",n).apply();runOnUiThread(()->{if(Transfers.hasQueued())startTransfers(null);});}}
        @JavascriptInterface public String jobs(){try{return Transfers.snapshot();}catch(Exception e){return "{\"jobs\":[]}";}}
        @JavascriptInterface public void cancel(String id){runOnUiThread(()->{try{if(id==null||Transfers.get(id)==null){message("Download not found.");return;}startTransfers(id);}catch(RuntimeException ex){message("Could not cancel download. Try again.");}});}
        @JavascriptInterface public void chooseMusicSource(String id,String raw){runOnUiThread(()->{
            String url=Video.url(raw==null?"":raw);
            if(url==null||!url.matches("https://www\\.youtube\\.com/watch\\?v=[A-Za-z0-9_-]{11}")){message("Enter a direct YouTube video link.");return;}
            if(Transfers.retryWithSource(MainActivity.this,id,url))startTransfers(null);
            else message("This song is not waiting for a manual match.");
        });}
        @JavascriptInterface public void retry(String id){runOnUiThread(()->{if(Transfers.retry(MainActivity.this,id))startTransfers(null);});}
        @JavascriptInterface public String savedPlaylists(){return PlaylistSync.list(MainActivity.this).toString();}
        @JavascriptInterface public void syncPlaylist(String raw){runOnUiThread(()->{
            JSONObject saved=PlaylistSync.get(MainActivity.this,raw);if(saved==null){message("Saved playlist not found.");return;}
            pool.submit(()->{
                try{
                    Engine.Task job=new Engine.Task();JSONObject refreshed=Music.inspect(saved.getString("url"),job);
                    JSONArray tracks=refreshed.getJSONArray("audio");List<JSONObject> batch=new ArrayList<>();
                    for(int n=0;n<tracks.length();n++){
                        JSONObject item=tracks.optJSONObject(n);
                        if(item!=null&&"music".equals(item.optString("mode")))batch.add(musicOption(item,saved.getString("quality"),saved.getJSONObject("extras")));
                    }
                    int added=Transfers.addBatch(MainActivity.this,refreshed,batch);
                    runOnUiThread(()->{if(added>0)startTransfers(null);message(added+" added · "+(batch.size()-added)+" already saved or queued");js("refreshJobs()");js("playlistSyncFinished()");});
                }catch(Exception ex){runOnUiThread(()->{message("Playlist sync unavailable. Try again later.");js("playlistSyncFinished()");});}
            });
        });}
        @JavascriptInterface public void repairLyrics(String id){runOnUiThread(()->{
            if(!repairing.add(id))return;
            pool.submit(()->{try{LyricsRepair.repair(getApplicationContext(),id);runOnUiThread(()->{message("Lyrics repaired. Original audio retained.");js("refreshJobs()");});}
            catch(Exception e){runOnUiThread(()->message("Repair failed: "+(e.getMessage()==null?"Could not read or write audio":e.getMessage())));}
            finally{runOnUiThread(()->{repairing.remove(id);js("repairFinished()");});}});
        });}
        @JavascriptInterface public void repairMusicBatch(String raw){runOnUiThread(()->{
            if(!repairing.add("batch"))return;
            pool.submit(()->{
                int ok=0,failed=0;
                try{JSONArray ids=new JSONArray(raw);Set<String> unique=new LinkedHashSet<>();
                    for(int i=0;i<Math.min(50,ids.length());i++)unique.add(ids.getString(i));
                    for(String id:unique){
                        synchronized(repairing){if(!repairing.add(id)){failed++;continue;}}
                        try{LyricsRepair.repair(getApplicationContext(),id,true);ok++;}catch(Exception e){failed++;}
                        finally{synchronized(repairing){repairing.remove(id);}}
                    }
                }catch(Exception ex){failed++;}
                final int success=ok,errors=failed;
                runOnUiThread(()->{repairing.remove("batch");message(success+" repaired · "+errors+" unavailable");js("refreshJobs()");js("batchRepairFinished()");});
            });
        });}
        @JavascriptInterface public void open(String id){runOnUiThread(()->openFile(id));}
    }
    @Override public void onBackPressed() {
        web.evaluateJavascript("window.goBack && goBack()",value->{if(!"true".equals(value))super.onBackPressed();});
    }
    @Override protected void onDestroy(){generation++;ready=false;if(updateCancel!=null)updateCancel.set(true);if(lookup!=null)lookup.cancel();if(catalogueTask!=null)catalogueTask.cancel();playlistArtwork.shutdownNow();statusPool.shutdownNow();pool.shutdownNow();updatePool.shutdownNow();web.removeJavascriptInterface("Mobile");web.destroy();super.onDestroy();}
}
