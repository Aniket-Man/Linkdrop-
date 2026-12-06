package app.linkdrop;
public final class MatchFallbackTest {
    private static void check(boolean yes,String label){if(!yes)throw new AssertionError(label);}
    public static void main(String[] args){
        check(MatchFallback.score("Halo","Beyoncé",261,"Beyonce - Halo (Official Audio)","Beyonce - Topic",260)>=80,"accent/title normalization");
        check(MatchFallback.score("A Thousand Years","Christina Perri",285,"Christina Perri - A Thousand Yeras (Official Audio)","Christina Perri",285)>=80,"small typo with matching duration");
        check(MatchFallback.score("Halo","Beyoncé",261,"Halo karaoke","Beyonce",261)<0,"wrong version");
        check(MatchFallback.score("Halo","Beyoncé",261,"Halo","Beyonce",500)<0,"wrong duration");
        check(MatchFallback.score("Halo","Beyoncé",261,"Halo","Different Artist",261)<0,"wrong artist");
        check(MatchFallback.score("A Thousand Years","Christina Perri",0,"A Thousand Yeras","Christina Perri",0)<0,"fuzzy requires duration");
        check(MatchFallback.score("আমার সোনার বাংলা","রবীন্দ্রনাথ ঠাকুর",200,"আমার সোনার বাংলা","রবীন্দ্রনাথ ঠাকুর",201)>=80,"Bengali script preserved");
        check(MatchFallback.queries("Song (feat. Guest)","Lead, Guest","Album").size()==3,"bounded query set");
        check(MatchFallback.queries("Song (feat. Guest)","Lead, Guest","Album").get(0).equals("Song Lead"),"feature stripping");
        System.out.println("Fallback matching checks passed");
    }
}
