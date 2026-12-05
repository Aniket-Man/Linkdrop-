package app.linkdrop;
public class FragmentPolicyTest {
    private static void eq(int expected,int actual){if(expected!=actual)throw new AssertionError(expected+" != "+actual);}
    public static void main(String[] args){
        eq(6,FragmentPolicy.workers(true,80000,false,false,0,false));
        eq(4,FragmentPolicy.workers(true,15000,false,false,0,false));
        eq(3,FragmentPolicy.workers(true,1000,false,false,0,false));
        eq(2,FragmentPolicy.workers(false,80000,false,false,0,false));
        eq(2,FragmentPolicy.workers(true,80000,true,false,0,false));
        eq(2,FragmentPolicy.workers(true,80000,false,true,0,false));
        eq(2,FragmentPolicy.workers(true,80000,false,false,2,false));
        eq(1,FragmentPolicy.workers(true,80000,false,false,3,false));
        eq(1,FragmentPolicy.workers(true,80000,false,false,0,true));
        if(!FragmentPolicy.backOff("(LD-VERIFY)")||FragmentPolicy.refreshCached("(LD-VERIFY)")||
           !FragmentPolicy.refreshCached("(LD-FORMAT)")||FragmentPolicy.refreshCached("(LD-AUTH)")||FragmentPolicy.refreshCached("(LD-HTTP)")||!FragmentPolicy.backOff("(LD-RATE)"))
            throw new AssertionError("retry classification");
        System.out.println("FragmentPolicy: passed");
    }
}
