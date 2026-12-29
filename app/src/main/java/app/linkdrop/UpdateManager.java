package app.linkdrop;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.content.pm.*;
import android.net.*;
import android.os.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

final class UpdateManager {
    static final String ROOT="https://github.com/Aniket-Man/Linkdrop-/releases/download/";
    private static final String LATEST= "https://github.com/Aniket-Man/Linkdrop-/releases/latest/download/update.json";
    static final String ACTION="app.linkdrop.UPDATE";
    static final int JOB=12404, NOTIFY=12405;
    private static final AtomicBoolean downloading=new AtomicBoolean();
    interface Progress {void update(long bytes,long total);}
    static android.content.SharedPreferences prefs(Context c){return c.getSharedPreferences("settings",0);}
    static long installedCode(Context c)throws Exception{return c.getPackageManager().getPackageInfo(c.getPackageName(),0).getLongVersionCode();}
    static String version(Context c){try{return c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionName;}catch(Exception ex){return "1.3.3";}}
    static boolean safeAsset(String url){
        return url!=null&&url.startsWith(ROOT)&&Pattern.matches("v[0-9]+\\.[0-9]+\\.[0-9]+(?:-[A-Za-z0-9.-]+)?/(?:Linkdrop-[A-Za-z0-9.-]+-arm64\\.apk|update\\.json)",url.substring(ROOT.length()));
    }
    private static boolean allowedRedirect(URL url){
        if(!"https".equals(url.getProtocol())||url.getUserInfo()!=null||url.getPort()!=-1)return false;
        String h=url.getHost().toLowerCase(Locale.ROOT);
        return h.equals("github.com")||h.equals("release-assets.githubusercontent.com")||h.equals("objects.githubusercontent.com");
    }
    private static HttpURLConnection connect(String input,long offset,boolean api)throws Exception{
        URL url=new URL(input);
        if(!api&&!safeAsset(input)&&!LATEST.equals(input))throw new IOException("Unexpected release asset");
        for(int i=0;i<5;i++){
            HttpURLConnection c=(HttpURLConnection)url.openConnection();c.setInstanceFollowRedirects(false);c.setConnectTimeout(8000);c.setReadTimeout(15000);c.setRequestProperty("User-Agent","LinkDrop-Updater/1.3.3");c.setRequestProperty("Accept-Encoding","identity");c.setUseCaches(false);c.setRequestProperty("Cache-Control","no-cache");
            if(api){c.setRequestProperty("Accept","application/vnd.github+json");c.setRequestProperty("X-GitHub-Api-Version","2022-11-28");}
            if(offset>0)c.setRequestProperty("Range","bytes="+offset+"-");
            int status=c.getResponseCode();
            if(status>=300&&status<400){
                String next=c.getHeaderField("Location");c.disconnect();if(api||next==null)throw new IOException("Unexpected redirect");
                URL target=new URL(url,next);if(!allowedRedirect(target))throw new IOException("Unexpected download host");url=target;continue;
            }
            if(status!=200&&status!=206){c.disconnect();throw new IOException("Update service HTTP "+status);}
            return c;
        }
        throw new IOException("Too many redirects");
    }
    private static String read(String url,int limit,boolean api)throws Exception{
        HttpURLConnection c=connect(url,0,api);
        try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(out.size()+n>limit)throw new IOException("Update response too large");out.write(b,0,n);}return out.toString("UTF-8");
        }finally{c.disconnect();}
    }
    private static String hex(byte[] bytes){StringBuilder b=new StringBuilder();for(byte n:bytes)b.append(String.format(Locale.ROOT,"%02x",n&255));return b.toString();}
    private static Set<String> certs(PackageInfo info)throws Exception{
        if(info==null||info.signingInfo==null)throw new IOException("APK signing information missing");
        Set<String> out=new HashSet<>();
        for(android.content.pm.Signature s:info.signingInfo.getApkContentsSigners())out.add(hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())));
        return out;
    }
    private static JSONObject validate(Context ctx,JSONObject item,long code,Set<String> certs)throws Exception{
        long version=item.optLong("versionCode");String url=item.optString("apkUrl"),digest=item.optString("sha256");
        if(version<=0)throw new IOException("Invalid release version");
        if(version<=code)return null;
        if(!ctx.getPackageName().equals(item.optString("packageName"))||!"arm64-v8a".equals(item.optString("abi")))throw new IOException("Update package or device architecture mismatch");
        if(!safeAsset(url)||!url.endsWith(".apk")||!digest.matches("[a-f0-9]{64}")||item.optLong("size")<=0||item.optLong("size")>350000000L)throw new IOException("Invalid release manifest");
        if(!certs.contains(item.optString("certificateSha256")))throw new IOException("Update signing certificate does not match this installation");
        return item;
    }
    private static boolean newerTag(String tag,String installed){
        try{String[] a=tag.substring(1).split("[-.]"),b=installed.split("[-.]");for(int i=0;i<3;i++){int x=Integer.parseInt(a[i]),y=Integer.parseInt(b[i]);if(x!=y)return x>y;}}catch(Exception ignored){}return false;
    }
    static boolean isPreview(Context ctx){return "app.linkdrop.preview".equals(ctx.getPackageName());}
    static JSONObject check(Context ctx)throws Exception{
        if(isPreview(ctx))return null;
        long code=installedCode(ctx);boolean beta=prefs(ctx).getString("channel","stable").equals("beta");
        if(!Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a"))throw new IOException("No ARM64 update for this device");
        Set<String> installed=certs(ctx.getPackageManager().getPackageInfo(ctx.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES));
        JSONObject best=null;long bestCode=code;String failure=null;boolean listed=false;
        try{
            JSONArray releases=new JSONArray(read("https://api.github.com/repos/Aniket-Man/Linkdrop-/releases?per_page=30",2000000,true));listed=true;
            for(int i=0;i<releases.length();i++){
                JSONObject release=releases.optJSONObject(i);if(release==null||release.optBoolean("draft")||(!beta&&release.optBoolean("prerelease")))continue;
                String tag=release.optString("tag_name");if(!tag.matches("v[0-9]+\\.[0-9]+\\.[0-9]+(?:-[A-Za-z0-9.-]+)?"))continue;
                JSONArray assets=release.optJSONArray("assets");String manifest=null;Set<String> urls=new HashSet<>();
                if(assets!=null)for(int k=0;k<assets.length();k++){JSONObject asset=assets.optJSONObject(k);if(asset==null)continue;String u=asset.optString("browser_download_url");if(!safeAsset(u)||!u.startsWith(ROOT+tag+"/"))continue;urls.add(u);if("update.json".equals(asset.optString("name")))manifest=u;}
                if(manifest==null){if(newerTag(tag,version(ctx)))failure="New release has no update manifest";continue;}
                try{
                    JSONObject item=new JSONObject(read(manifest,64000,false));
                    if(item.optLong("versionCode")<=0)throw new IOException("Invalid release version");if(item.optLong("versionCode")<=bestCode)continue;
                    validate(ctx,item,bestCode,installed);
                    if(!urls.contains(item.optString("apkUrl")))throw new IOException("APK missing from release");
                    String notes=release.optString("body","");item.put("notes",notes.substring(0,Math.min(6000,notes.length())));item.put("beta",release.optBoolean("prerelease"));best=item;bestCode=item.optLong("versionCode");
                }catch(Exception ex){if(newerTag(tag,version(ctx)))failure=ex.getMessage()==null?"Manifest could not be read":ex.getMessage();}
            }
        }catch(Exception e){failure=e.getMessage()==null?"GitHub release list unavailable":e.getMessage();}
        // Public stable latest asset works independently of the GitHub API quota/list cache.
        if(!beta||best==null)try{
            JSONObject stable=new JSONObject(read(LATEST,64000,false));
            JSONObject checked=validate(ctx,stable,bestCode,installed);
            if(checked!=null){checked.put("beta",false);checked.put("notes","Stable LinkDrop update");return checked;}
            if(best==null&&listed&&failure==null)return null;
            if(best==null&&!listed&&stable.optLong("versionCode")==code)return null;
        }catch(Exception e){if(failure==null)failure=e.getMessage()==null?"Latest release could not be read":e.getMessage();}
        if(best!=null)return best;
        if(failure!=null)throw new IOException(failure);
        return null;
    }
    static void schedule(Context ctx){
        JobScheduler scheduler=ctx.getSystemService(JobScheduler.class);
        if(scheduler==null)return;
        if(isPreview(ctx)||!prefs(ctx).getBoolean("autoUpdate",true)){scheduler.cancel(JOB);return;}
        if(scheduler.getPendingJob(JOB)==null)scheduler.schedule(new JobInfo.Builder(JOB,new ComponentName(ctx,UpdateCheckJob.class)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(6*60*60*1000L).build());
    }
    static void cacheOffer(Context ctx,JSONObject info){
        android.content.SharedPreferences.Editor e=prefs(ctx).edit();
        if(info==null)e.remove("cachedUpdate");else e.putString("cachedUpdate",info.toString());
        e.apply();
    }
    static JSONObject cachedOffer(Context ctx){
        try{JSONObject item=new JSONObject(prefs(ctx).getString("cachedUpdate",""));if(item.optBoolean("beta")&&!prefs(ctx).getString("channel","stable").equals("beta"))return null;
            return validate(ctx,item,installedCode(ctx),certs(ctx.getPackageManager().getPackageInfo(ctx.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES)));
        }catch(Exception e){return null;}
    }
    static boolean readyFor(Context ctx,JSONObject item){return apkFile(ctx).isFile()&&apkFile(ctx).length()==item.optLong("size")&&item.optString("sha256").equals(prefs(ctx).getString("verifiedHash",""));}
    static void notifyAvailable(Context ctx,JSONObject info){
        if(!prefs(ctx).getBoolean("updateNotify",true))return;
        if(Build.VERSION.SDK_INT>=33&&ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return;
        long code=info.optLong("versionCode");if(prefs(ctx).getLong("notifiedVersion",0)>=code)return;
        NotificationManager nm=ctx.getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel("updates","App updates",NotificationManager.IMPORTANCE_DEFAULT));
        Intent i=new Intent(ctx,MainActivity.class).setAction(ACTION).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi=PendingIntent.getActivity(ctx,NOTIFY,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        nm.notify(NOTIFY,new Notification.Builder(ctx,"updates").setSmallIcon(R.drawable.notify).setContentTitle("New update available").setContentText("LinkDrop v"+info.optString("versionName")+" is ready to download.").setContentIntent(pi).addAction(new Notification.Action.Builder(null,"View update",pi).build()).setAutoCancel(true).build());
        prefs(ctx).edit().putLong("notifiedVersion",code).apply();
    }
    static File apkFile(Context c){return new File(c.getCacheDir(),"verified-update.apk");}
    static boolean busy(){return downloading.get();}
    static File download(Context ctx,JSONObject info,Progress progress,AtomicBoolean canceled,Runnable verifying)throws Exception{
        if(!downloading.compareAndSet(false,true))throw new IOException("Update already downloading");
        File part=new File(ctx.getCacheDir(),"update.part"),ready=apkFile(ctx);
        try{
            if(canceled.get())throw new InterruptedIOException("Update download canceled");
            if(info.optLong("versionCode")<=installedCode(ctx))throw new IOException("Update is not newer");
            if(prefs(ctx).getBoolean("wifiOnly",false)){
                android.net.ConnectivityManager cm=ctx.getSystemService(android.net.ConnectivityManager.class);
                NetworkCapabilities caps=cm.getNetworkCapabilities(cm.getActiveNetwork());
                if(caps==null||!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))throw new IOException("Connect to Wi-Fi to download updates.");
            }
            String url=info.getString("apkUrl"),sha=info.getString("sha256");long total=info.getLong("size");
            if(!safeAsset(url)||!sha.matches("[a-f0-9]{64}")||total<=0||total>350000000L)throw new IOException("Invalid update manifest");
            String prior=prefs(ctx).getString("partialHash","");
            if(!sha.equals(prior)||part.length()>total)part.delete();
            prefs(ctx).edit().putString("partialHash",sha).apply();
            long offset=part.length();
            if(ctx.getCacheDir().getUsableSpace()<total-offset+16000000L)throw new IOException("Not enough storage for update");
            if(offset<total){
                HttpURLConnection c=connect(url,offset,false);
                try{
                    if(c.getResponseCode()==200)offset=0;
                    else if(offset==0||!String.valueOf(c.getHeaderField("Content-Range")).startsWith("bytes "+offset+"-"))throw new IOException("Invalid resume response");
                    try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(part,offset>0)){
                        byte[] b=new byte[65536];int n;long count=offset,stamp=0;while((n=in.read(b))!=-1){
                            if(canceled.get()||Thread.currentThread().isInterrupted())throw new InterruptedIOException("Update download canceled");
                            count+=n;if(count>total)throw new IOException("Update exceeds declared size");out.write(b,0,n);
                            long now=SystemClock.elapsedRealtime();if(now-stamp>=250){stamp=now;progress.update(count,total);}
                        }
                        if(count!=total)throw new IOException("Update download incomplete");
                    }
                }finally{c.disconnect();}
            }
            if(canceled.get())throw new InterruptedIOException("Update download canceled");
            verifying.run();
            MessageDigest md=MessageDigest.getInstance("SHA-256");
            try(InputStream in=new FileInputStream(part)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)md.update(b,0,n);}
            if(!sha.equals(hex(md.digest()))){part.delete();throw new IOException("Update checksum mismatch");}
            PackageManager pm=ctx.getPackageManager();
            // Package parsing requires an APK extension. Never expose an unverified file to the installer.
            File candidate=new File(ctx.getCacheDir(),"candidate-update.apk");
            java.nio.file.Files.move(part.toPath(),candidate.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            PackageInfo archive=pm.getPackageArchiveInfo(candidate.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
            if(archive==null||!ctx.getPackageName().equals(archive.packageName)||archive.getLongVersionCode()!=info.getLong("versionCode")||!certs(archive).equals(certs(pm.getPackageInfo(ctx.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES)))){candidate.delete();throw new IOException("Update package or signing certificate mismatch");}
            java.nio.file.Files.move(candidate.toPath(),ready.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            prefs(ctx).edit().remove("partialHash").putString("verifiedHash",sha).apply();return ready;
        }finally{downloading.set(false);}
    }
    static void install(Activity activity)throws Exception{
        File file=apkFile(activity);if(!file.isFile())throw new IOException("Download the verified update first");
        PackageManager pm=activity.getPackageManager();
        PackageInfo archive=pm.getPackageArchiveInfo(file.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
        if(archive==null||!activity.getPackageName().equals(archive.packageName)||archive.getLongVersionCode()<=installedCode(activity)||!certs(archive).equals(certs(pm.getPackageInfo(activity.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES))))throw new IOException("Update signature or version mismatch");
        if(!pm.canRequestPackageInstalls()){
            activity.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+activity.getPackageName())));
            throw new IOException("Allow installation from Linkdrop, then tap Install update again.");
        }
        Intent intent=new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://"+activity.getPackageName()+".updates/update.apk"),"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(intent);
    }
}
