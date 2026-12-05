package app.linkdrop;
public final class RequestGateTest {
    public static void main(String[] args)throws Exception{
        RequestGate g=new RequestGate();g.check(1000);g.record("(LD-NETWORK)",1000);g.check(1000);
        g.record("(LD-RATE)",1000);
        if(g.remaining(1000)!=120000)throw new AssertionError();
        try{g.check(2000);throw new AssertionError("cooldown not enforced");}catch(java.io.IOException e){if(!e.getMessage().contains("LD-COOLDOWN"))throw e;}
        g.record("(LD-VERIFY)",3000);
        if(g.remaining(121000)!=2000)throw new AssertionError();
        g.check(123000);
        System.out.println("RequestGate passed");
    }
}
