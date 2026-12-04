package app.linkdrop;

import java.util.*;

/** Validated settings shared by the music picker and transfer worker. */
final class AudioQuality {
    static final String[] IDS={"original","mp3-128","mp3-192","mp3-256","mp3-320","m4a-original","m4a-128","m4a-192","m4a-256","opus-original","opus-64","opus-96","opus-128","opus-160","flac"};
    static boolean valid(String id){return Arrays.asList(IDS).contains(id);}
    static String label(String id){
        if(!valid(id))throw new IllegalArgumentException("Unknown audio quality");
        if(id.equals("original"))return "Original audio";
        if(id.equals("flac"))return "FLAC (conversion)";
        String[] parts=id.split("-");return parts[0].toUpperCase(Locale.ROOT)+" · "+(parts[1].equals("original")?"Original":parts[1]+" kbps");
    }
    static String selector(String id){
        if(!valid(id))throw new IllegalArgumentException("Unknown audio quality");
        if(id.equals("m4a-original"))return "bestaudio[ext=m4a]";
        if(id.equals("opus-original"))return "bestaudio[acodec=opus]";
        return "bestaudio/best";
    }
    static String extension(String id){
        if(!valid(id))throw new IllegalArgumentException("Unknown audio quality");
        return id.equals("original")||id.endsWith("-original")?null:id.split("-")[0];
    }
    static List<String> encoding(String id){
        if(!valid(id))throw new IllegalArgumentException("Unknown audio quality");
        String ext=extension(id);if(ext==null)return Arrays.asList("-c:a","copy");
        if(ext.equals("flac"))return Arrays.asList("-c:a","flac");
        String codec=ext.equals("mp3")?"libmp3lame":ext.equals("m4a")?"aac":"libopus";
        return Arrays.asList("-c:a",codec,"-b:a",id.split("-")[1]+"k");
    }
    static List<String> args(String id){
        if(!valid(id))throw new IllegalArgumentException("Unknown audio quality");
        return Arrays.asList("-x","--audio-format",id.equals("opus-original")?"opus":"best");
    }
}
