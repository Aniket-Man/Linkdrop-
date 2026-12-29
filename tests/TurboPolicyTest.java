package app.linkdrop;
public final class TurboPolicyTest {
 static void check(boolean x,String m){if(!x)throw new AssertionError(m);}
 public static void main(String[] args){
    long m=TurboPolicy.MIB;
    check(TurboPolicy.fileCap(5*m,true)==1,"small songs use one connection");
    check(TurboPolicy.fileCap(5*TurboPolicy.GIB,true)==8,"large file cap");
    check(TurboPolicy.fileCap(5*TurboPolicy.GIB,false)==1,"no byte ranges");
    check(TurboPolicy.initialConnections(5*m,true,0,1)==0,"no budget");
    check(TurboPolicy.initialConnections(5*TurboPolicy.GIB,true,8,1)==4,"conservative large transfer");
    check(TurboPolicy.jobLimit(5,900,false,false,0)==2,"slow network");
    check(TurboPolicy.jobLimit(5,100000,false,false,2)==1,"thermal");
    check(TurboPolicy.connectionCap(true,100000,true,false,0)==1,"battery saver");
    check(TurboPolicy.connectionCap(false,100000,false,false,0)==4,"fast metered");
    check(TurboPolicy.connectionCap(false,4000,false,false,0)==2,"slow metered");
    TurboPolicy.Controller c=new TurboPolicy.Controller();
    check(c.observe(1000,8,true,false,false)==2,"trial");
    check(c.observe(1010,8,true,false,false)==1,"weak gain reverts");
    c.observe(1000,8,true,false,false);c.observe(1000,8,true,false,false);
    check(c.observe(1000,8,true,false,false)==2,"retry gradual trial");
    check(c.observe(1500,8,true,false,false)==2,"meaningful gain");
    check(c.observe(1500,8,true,true,false)==1,"congestion reduces");
    check(c.observe(1500,8,true,false,true)==0,"429 stops admissions");
    check(c.observe(2000,8,true,false,false)==0,"no automatic restart");
    ConnectionBudget b=new ConnectionBudget();b.limit(5);
    check(b.acquire("a",4)==4&&b.acquire("b",4)==1&&b.used()==5,"shared budget");
    check(b.acquire("a",1)==0&&b.acquire("c",1)==0,"no duplicate or oversubscription");
    b.shrink("a",3);check(b.used()==4,"release completed audio slot");b.shrink("a",4);check(b.used()==4,"cannot expand lease");
    b.limit(2);b.release("b");check(b.available()==0,"drain after reduction");
    b.release("a");check(b.acquire("c",4)==2,"new reduced budget");b.release("c");b.release("c");check(b.used()==0,"idempotent cleanup");
    System.out.println("Turbo policy and shared connection budget passed");
 }
}
