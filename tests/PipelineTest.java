package app.linkdrop;
import java.util.*;
public final class PipelineTest {
    static void check(boolean x,String m){if(!x)throw new AssertionError(m);}
    static void request(Pipeline p,String id,Pipeline.Stage stage){check(p.request(id,stage),"request "+id);}
    static void add(Pipeline p,String id,Pipeline.Stage stage){p.register(id);request(p,id,stage);}
    static void enter(Pipeline p,String id,Pipeline.Stage stage,int slots){check(p.tryEnter(id,stage,slots),"enter "+id);}
    public static void main(String[] args){
        Pipeline.Stage M=Pipeline.Stage.MATCH,D=Pipeline.Stage.DOWNLOAD,F=Pipeline.Stage.FINISH;
        check(Pipeline.capacity(1)==1&&Pipeline.capacity(5)==9,"bounded admission");
        Pipeline p=new Pipeline();
        for(int i=0;i<5;i++){String id="d"+i;add(p,id,D);enter(p,id,D,5);}
        add(p,"m1",M);add(p,"m2",M);enter(p,"m1",M,5);enter(p,"m2",M,5);
        request(p,"d0",F);enter(p,"d0",F,5);
        request(p,"m1",D);enter(p,"m1",D,5);
        check(p.count(D)==5&&p.count(F)==1&&p.count(M)==1,"download continues while finalizing");
        request(p,"d1",F);enter(p,"d1",F,5);
        request(p,"d2",F);
        check(!p.tryEnter("d2",F,5),"finish cap");
        p.remove("d0");enter(p,"d2",F,5);
        add(p,"waiting",D);add(p,"later",D);
        check(!p.tryEnter("later",D,5),"FIFO");
        check(p.count(D)==3,"released transfer slots");
        enter(p,"waiting",D,5);enter(p,"later",D,5);
        List<String> blocked=p.blockPending();
        check(blocked.equals(Arrays.asList("m2")),"rate limit stops matching not transfers/finish");
        check(!p.request("m2",D),"blocked job cannot begin new transfer");
        p.remove("m2");
        Pipeline q=new Pipeline();add(q,"a",D);enter(q,"a",D,5);add(q,"b",M);
        check(!q.tryEnter("b",M,1),"resource pressure prevents new overlap");
        request(q,"a",F);check(!q.tryEnter("b",M,1),"finish priority in conservative mode");
        enter(q,"a",F,1);q.remove("a");enter(q,"b",M,1);
        q.remove("b");check(q.count(M)==0,"cancellation releases lease");
        Pipeline r=new Pipeline();add(r,"one",M);add(r,"two",M);add(r,"three",M);
        enter(r,"one",M,5);enter(r,"two",M,5);check(!r.tryEnter("three",M,5),"match cap");
        r.remove("one");enter(r,"three",M,5);
        Pipeline mixed=new Pipeline();add(mixed,"file",D);add(mixed,"media",D);add(mixed,"pending",M);
        enter(mixed,"file",D,5);enter(mixed,"media",D,5);enter(mixed,"pending",M,5);
        List<String> mixedBlocked=mixed.blockPending(id->!id.equals("file"),id->false);
        check(mixedBlocked.equals(Arrays.asList("media","pending"))&&!mixed.blocked("file"),
            "provider limit isolates direct files and still blocks media jobs waiting for a connection");
        System.out.println("Pipeline limits, FIFO, cancellation, stage overlap and rate-limit checks passed");
    }
}
