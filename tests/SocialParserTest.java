package app.linkdrop;
import java.io.IOException;
public final class SocialParserTest {
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception{
        String fixture="[[2,\"\",{\"description\":\"Directory metadata\"}],[3,\"https://scontent.example.cdninstagram.com/photo.jpg?token=abc\",{\"extension\":\"jpg\",\"caption\":\"Instagram photo\"}],[3,\"https://pbs.twimg.com/media/photo?format=jpg&name=orig\",{\"content\":\"X photo\"}],[3,\"https://video.twimg.com/ext_tw_video/a.mp4\",{\"extension\":\"mp4\"}],[3,\"https://video.twimg.com/ext_tw_video/b.mp4\",{\"extension\":\"mp4\",\"type\":\"animated_gif\"}],[3,\"https://pbs.twimg.com/media/photo?format=jpg&name=small\",{}],[6,\"https://pbs.twimg.com/media/not-a-file.jpg\",{}],[3,\"https://evil.example/test.jpg\",{}]]";
        Social.Post post=Social.parse(fixture);
        check(post.entries.size()==4,"Expected four unique media URLs, got "+post.entries.size());
        check(post.entries.get(0).kind.equals("photo")&&post.entries.get(0).ext.equals("jpg"),"Instagram photo");
        check(post.entries.get(1).kind.equals("photo")&&post.entries.get(1).ext.equals("jpg"),"X photo query format");
        check(post.entries.get(2).kind.equals("video"),"X video");check(post.entries.get(3).kind.equals("animated"),"Animated media");
        check(post.entries.get(0).thumb.equals(post.entries.get(0).url),"Photo thumbnail");check(post.caption.equals("Instagram photo"),"Caption metadata");
        try{Social.parse("[[2,\"https://pbs.twimg.com/media/a.jpg\",{}]]");throw new AssertionError("Directory message treated as media");}catch(IOException expected){}
        System.out.println("Social parser fixtures passed");
    }
}
