package app.linkdrop;

import android.app.Activity;
import android.content.*;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Size;
import android.webkit.WebResourceResponse;
import org.json.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;

final class StatusSaver {
    static final int PICK=742;
    private final Activity activity;
    private final SharedPreferences prefs;
    private final Map<String,Item> items=new LinkedHashMap<>();
    private static final class Item {
        final String id,name,mime;final Uri uri;final long size,modified;
        Item(String id,String name,String mime,Uri uri,long size,long modified){this.id=id;this.name=name;this.mime=mime;this.uri=uri;this.size=size;this.modified=modified;}
    }
    StatusSaver(Activity activity){this.activity=activity;prefs=activity.getSharedPreferences("status_saver",0);}
    boolean guideSeen(){return prefs.getBoolean("guideSeen",false);}
    void finishGuide(){prefs.edit().putBoolean("guideSeen",true).apply();}
    Uri tree(){String s=prefs.getString("tree","");if(s.isEmpty())return null;Uri uri=Uri.parse(s);for(UriPermission p:activity.getContentResolver().getPersistedUriPermissions())if(p.isReadPermission()&&p.getUri().equals(uri))return uri;return null;}
    static boolean permitted(String id){
        if(id==null)return false;
        String p=id.toLowerCase(Locale.ROOT);
        return p.matches("(?:primary|[a-z0-9-]+):android/media/com\\.whatsapp(?:\\.w4b)?/whatsapp(?: business)?/media(?:/\\.statuses)?")
            ||p.matches("(?:primary|[a-z0-9-]+):whatsapp(?: business)?/media(?:/\\.statuses)?");
    }
    void pick(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try{i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,DocumentsContract.buildDocumentUri("com.android.externalstorage.documents","primary:Android/media/com.whatsapp/WhatsApp/Media"));}catch(Exception ignored){}
        activity.startActivityForResult(i,PICK);
    }
    boolean accept(Intent data){
        if(data==null||data.getData()==null)return false;Uri uri=data.getData();
        if(!"com.android.externalstorage.documents".equals(uri.getAuthority())||!DocumentsContract.isTreeUri(uri)||!permitted(DocumentsContract.getTreeDocumentId(uri)))return false;
        try{
            Uri old=tree();activity.getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            prefs.edit().putString("tree",uri.toString()).apply();
            if(old!=null&&!old.equals(uri))try{activity.getContentResolver().releasePersistableUriPermission(old,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception ignored){}
            return true;
        }catch(Exception e){return false;}
    }
    void openWhatsApp(){for(String pkg:new String[]{"com.whatsapp","com.whatsapp.w4b"})try{Intent i=activity.getPackageManager().getLaunchIntentForPackage(pkg);if(i!=null){activity.startActivity(i);return;}}catch(Exception ignored){}throw new IllegalStateException("WhatsApp is not installed or could not be opened.");}
    private static String key(String value)throws Exception{
        byte[] d=MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));StringBuilder b=new StringBuilder();for(byte x:d)b.append(String.format(Locale.ROOT,"%02x",x&255));return b.toString();
    }
    private static final String[] COLS={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_SIZE,DocumentsContract.Document.COLUMN_LAST_MODIFIED};
    private Cursor children(Uri tree,String id){return activity.getContentResolver().query(DocumentsContract.buildChildDocumentsUriUsingTree(tree,id),COLS,null,null,null);}
    JSONArray scan()throws Exception{
        Uri tree=tree();if(tree==null)throw new SecurityException("Choose the WhatsApp Media or .Statuses folder first.");
        String id=DocumentsContract.getTreeDocumentId(tree);if(!permitted(id))throw new SecurityException("Invalid status folder");
        if(!id.toLowerCase(Locale.ROOT).endsWith("/.statuses")){
            String found=null;try(Cursor c=children(tree,id)){if(c!=null)while(c.moveToNext())if(".Statuses".equalsIgnoreCase(c.getString(1))&&DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2))&&c.getString(0).equalsIgnoreCase(id+"/.Statuses")){found=c.getString(0);break;}}
            if(found==null){synchronized(items){items.clear();}return new JSONArray();}id=found;
        }
        ArrayList<Item> found=new ArrayList<>();try(Cursor c=children(tree,id)){if(c!=null)while(c.moveToNext()){
            String doc=c.getString(0),name=c.getString(1),mime=c.getString(2);if(name==null||mime==null||doc==null||!doc.startsWith(id+"/")||doc.substring(id.length()+1).contains("/"))continue;
            if(!Arrays.asList("image/jpeg","image/png","image/webp","video/mp4","video/3gpp","video/webm").contains(mime))continue;
            Uri u=DocumentsContract.buildDocumentUriUsingTree(tree,doc);long size=c.isNull(3)?0:c.getLong(3),modified=c.isNull(4)?0:c.getLong(4);
            found.add(new Item(key(u.toString()+"|"+size+"|"+modified),name,mime,u,size,modified));
        }}
        found.sort((x,y)->Long.compare(y.modified,x.modified));JSONArray list=new JSONArray();synchronized(items){items.clear();for(Item item:found){items.put(item.id,item);list.put(Video.obj("id",item.id,"name",item.name,"type",item.mime.startsWith("image/")?"photo":"video","bytes",item.size,"saved",saved(item),"thumbnail","status-thumb/"+item.id+".jpg"));}}return list;
    }
    private Item item(String id)throws IOException{synchronized(items){Item i=items.get(id);if(i==null)throw new IOException("Status is no longer available. Refresh.");return i;}}
    private boolean saved(Item i){String raw=prefs.getString("saved."+i.id,"");if(raw.isEmpty())return false;try(Cursor c=activity.getContentResolver().query(Uri.parse(raw),new String[]{MediaStore.Downloads._ID},null,null,null)){return c!=null&&c.moveToFirst();}catch(Exception e){return false;}}
    WebResourceResponse thumbnail(String id){
        try{Item i=item(id);if(tree()==null)return null;Bitmap bitmap=activity.getContentResolver().loadThumbnail(i.uri,new Size(320,320),null);ByteArrayOutputStream out=new ByteArrayOutputStream();bitmap.compress(Bitmap.CompressFormat.JPEG,82,out);bitmap.recycle();return new WebResourceResponse("image/jpeg",null,new ByteArrayInputStream(out.toByteArray()));}catch(Exception e){return null;}
    }
    void preview(String id)throws Exception{Item i=item(id);if(tree()==null)throw new SecurityException("Folder access expired.");activity.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(i.uri,i.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));}
    synchronized String save(String id)throws Exception{
        Item i=item(id);if(tree()==null)throw new SecurityException("Folder access expired.");if(saved(i))return "Already saved";
        String name=i.name.replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|]","_");if(name.isEmpty()||name.startsWith("."))name="status-"+id.substring(0,10)+(i.mime.startsWith("video/")?".mp4":".jpg");
        ContentValues v=new ContentValues();v.put(MediaStore.Downloads.DISPLAY_NAME,name);v.put(MediaStore.Downloads.MIME_TYPE,i.mime);v.put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/Linkdrop/WhatsApp");v.put(MediaStore.Downloads.IS_PENDING,1);
        ContentResolver r=activity.getContentResolver();Uri dest=r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,v);if(dest==null)throw new IOException("Unable to create download.");
        boolean committed=false;
        try{try(InputStream in=r.openInputStream(i.uri);OutputStream out=r.openOutputStream(dest)){if(in==null||out==null)throw new IOException("Media is no longer available.");byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();out.write(b,0,n);}}
            v.clear();v.put(MediaStore.Downloads.IS_PENDING,0);committed=r.update(dest,v,null,null)==1;if(!committed)throw new IOException("Unable to publish saved media.");prefs.edit().putString("saved."+i.id,dest.toString()).apply();try{Transfers.addSavedStatus(activity,i.id,name,i.mime,dest,i.size);}catch(Exception ignored){}return "Saved";
        }finally{if(!committed)r.delete(dest,null,null);}
    }
}
