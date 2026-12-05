package app.linkdrop;
import org.json.JSONObject;
final class Video {
 static JSONObject obj(Object... args)throws Exception{JSONObject o=new JSONObject();for(int i=0;i<args.length;i+=2)o.put((String)args[i],args[i+1]);return o;}
 static JSONObject choices(JSONObject info,String url){throw new UnsupportedOperationException();}
}
