package app.linkdrop;
import java.util.*;
public class AudioQualityTest {
 public static void main(String[] args){
  for(String id:AudioQuality.IDS){if(!AudioQuality.valid(id)||AudioQuality.label(id).isEmpty()||AudioQuality.args(id).isEmpty())throw new AssertionError(id);}
  if(AudioQuality.valid("mp3-999")||AudioQuality.valid(null))throw new AssertionError("invalid quality accepted");
  if(!AudioQuality.encoding("mp3-320").equals(Arrays.asList("-c:a","libmp3lame","-b:a","320k")))throw new AssertionError("MP3");
  if(!AudioQuality.encoding("opus-96").contains("96k")||!AudioQuality.selector("m4a-original").equals("bestaudio[ext=m4a]")||!AudioQuality.encoding("flac").contains("flac"))throw new AssertionError("formats");
  try{AudioQuality.args("invalid");throw new AssertionError("accepted invalid option");}catch(IllegalArgumentException expected){}
  System.out.println("AudioQuality: 15 choices and validation passed");
 }
}
