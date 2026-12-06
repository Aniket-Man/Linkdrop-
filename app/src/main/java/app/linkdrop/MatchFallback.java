package app.linkdrop;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Conservative fallback only: no change to the existing exact-match fast path. */
final class MatchFallback {
    private static final String[] VERSIONS={"cover","karaoke","reaction","remix","live","slowed","sped up","instrumental","acoustic","nightcore","demo","radio edit","extended mix","re recorded"};
    static String norm(String value){
        String s=Normalizer.normalize(value==null?"":value,Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        s=s.replaceAll("(?<=\\p{IsLatin})\\p{M}+","");
        return Normalizer.normalize(s,Normalizer.Form.NFKC).replaceAll("[^\\p{L}\\p{N}\\p{M}]+"," ").trim();
    }
    static boolean has(String a,String b){return !b.isEmpty()&&(" "+a+" ").contains(" "+b+" ");}
    static String cleanTitle(String value){
        String s=value==null?"":value.trim();
        s=s.replaceAll("(?i)\\s*[\\[(](?:feat\\.?|ft\\.?|featuring)\\s+[^\\])]+[\\])]\\s*$","");
        s=s.replaceAll("(?i)\\s+[\\[(]?(?:feat\\.?|ft\\.?|featuring)\\s+.*$","");
        return s.trim();
    }
    static String leadArtist(String artist){
        String[] parts=artist.split("(?i)\\s*(?:,|;|\\s+(?:feat\\.?|ft\\.?|featuring)\\s+)\\s*",2);
        return parts[0].trim();
    }
    static String candidateTitle(String title,String artist){
        String s=norm(cleanTitle(title)),a=norm(artist);
        if(!a.isEmpty()&&s.startsWith(a+" "))s=s.substring(a.length()+1);
        else if(!a.isEmpty()&&s.endsWith(" "+a))s=s.substring(0,s.length()-a.length()-1);
        String[] suffixes={"official music video","official lyric video","official audio","official video","lyric video","lyrics video","official lyrics","lyrics","visualizer","hd"};
        for(String suffix:suffixes)if(s.endsWith(" "+suffix)){s=s.substring(0,s.length()-suffix.length()-1);break;}
        return s.trim();
    }
    static List<String> queries(String title,String artist,String album){
        String t=cleanTitle(title),a=leadArtist(artist);
        LinkedHashSet<String> q=new LinkedHashSet<>();
        if(!t.isEmpty()&&!a.isEmpty()){
            q.add(t+" "+a);
            q.add(a+" "+t+" topic");
            if(!album.trim().isEmpty())q.add(t+" "+a+" "+album.trim());
            else q.add(t+" "+a+" audio");
        }
        return new ArrayList<>(q);
    }
    private static double similarity(String a,String b){
        if(a.equals(b))return 1;
        if(a.isEmpty()||b.isEmpty()||a.length()>300||b.length()>300)return 0;
        int[] row=new int[b.length()+1];
        for(int j=0;j<row.length;j++)row[j]=j;
        for(int i=1;i<=a.length();i++){
            int prev=row[0];row[0]=i;
            for(int j=1;j<=b.length();j++){int old=row[j];row[j]=Math.min(Math.min(row[j]+1,row[j-1]+1),prev+(a.charAt(i-1)==b.charAt(j-1)?0:1));prev=old;}
        }
        return 1.0-(double)row[b.length()]/Math.max(a.length(),b.length());
    }
    /** Reject weak, version-mismatched, or duration-inconsistent candidates. */
    static int score(String title,String artist,long duration,String hitTitle,String channel,long hitDuration){
        String t=norm(cleanTitle(title)), raw=norm(hitTitle), a=norm(artist), lead=norm(leadArtist(artist));
        if(t.isEmpty()||a.isEmpty()||raw.isEmpty())return -1;
        String author=norm(channel);
        boolean full=has(raw,a)||has(author,a);
        boolean primary=has(raw,lead)||has(author,lead);
        if(!full&&!primary)return -1;
        for(String version:VERSIONS)if(has(raw,version)!=has(t,version))return -1;
        if(has(t,"remaster")&&!has(raw,"remaster")&&!has(raw,"remastered"))return -1;
        boolean timed=duration>0&&hitDuration>0;
        long delta=timed?Math.abs(duration-hitDuration):Long.MAX_VALUE;
        if(timed&&delta>Math.max(5,Math.min(12,duration/25)))return -1;
        String h=candidateTitle(hitTitle,full?artist:leadArtist(artist));
        double sim=Math.max(similarity(t,h),similarity(t,raw));
        boolean exact=sim==1.0;
        // Missing duration is acceptable only for exact normalized title and full artist evidence.
        if(!timed&&(!exact||!full))return -1;
        if(!exact&&(t.length()<6||sim<.87||!timed||delta>5))return -1;
        if(!full&&(!exact||!timed||delta>5))return -1;
        return (int)Math.round(55*sim)+(full?25:18)+(timed?20-(int)Math.min(12,delta):0);
    }
    static boolean sameRecording(String a,String b,String artist,long da,long db){
        return candidateTitle(a,artist).equals(candidateTitle(b,artist))&&da>0&&db>0&&Math.abs(da-db)<=3;
    }
    private MatchFallback(){}
}
