package app.linkdrop;
public final class StreamBudgetTest {
    public static void main(String[] args){
        if(StreamBudget.share(8,2)!=4||StreamBudget.share(8,5)!=1||StreamBudget.share(1,0)!=1)throw new AssertionError("fair share");
        if(StreamBudget.video(1,5*TurboPolicy.GIB)!=0||StreamBudget.video(8,5*TurboPolicy.GIB)!=7||StreamBudget.video(8,5*TurboPolicy.MIB)!=1)throw new AssertionError("split budget");
        if(StreamBudget.video(8,0)!=7)throw new AssertionError("unknown size can use probed budget");
        for(int n=2;n<=8;n++)if(StreamBudget.video(n,5*TurboPolicy.GIB)+1>n)throw new AssertionError("oversubscribed");
        System.out.println("Shared video/audio stream allocation passed");
    }
}
