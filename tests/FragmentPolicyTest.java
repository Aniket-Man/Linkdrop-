package app.linkdrop;
public class FragmentPolicyTest {
    private static void eq(int expected,int actual){if(expected!=actual)throw new AssertionError(expected+" != "+actual);}
    public static void main(String[] args){
        eq(8,FragmentPolicy.workers(true,80000,false,false,0));
        eq(4,FragmentPolicy.workers(true,15000,false,false,0));
        eq(3,FragmentPolicy.workers(true,1000,false,false,0));
        eq(4,FragmentPolicy.workers(false,80000,false,false,0));
        eq(2,FragmentPolicy.workers(false,15000,false,false,0));
        eq(2,FragmentPolicy.workers(true,80000,true,false,0));
        eq(2,FragmentPolicy.workers(true,80000,false,true,0));
        eq(2,FragmentPolicy.workers(true,80000,false,false,2));
        eq(1,FragmentPolicy.workers(true,80000,false,false,3));
        if(FragmentPolicy.refreshCached("(LD-VERIFY)")||
           !FragmentPolicy.refreshCached("(LD-FORMAT)")||FragmentPolicy.refreshCached("(LD-AUTH)")||FragmentPolicy.refreshCached("(LD-HTTP)")||FragmentPolicy.refreshCached("(LD-RATE)"))
            throw new AssertionError("retry classification");
        System.out.println("FragmentPolicy: passed");
    }
}
