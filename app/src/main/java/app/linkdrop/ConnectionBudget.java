package app.linkdrop;
import java.util.*;

/** Per-transfer leases shared by both engines. Lower limits drain existing transfers;
 * they never interrupt a healthy transfer or permit another connection above budget. */
final class ConnectionBudget {
    private final Map<String,Integer> leases=new HashMap<>();
    private int cap=1;
    synchronized void limit(int value){cap=Math.max(1,Math.min(TurboPolicy.MAX_CONNECTIONS,value));}
    synchronized int used(){int n=0;for(int v:leases.values())n+=v;return n;}
    synchronized int available(){return Math.max(0,cap-used());}
    synchronized int acquire(String id,int requested){
        if(id==null||id.isEmpty()||leases.containsKey(id)||requested<=0)return 0;
        int grant=Math.min(requested,available());if(grant>0)leases.put(id,grant);return grant;
    }
    synchronized void shrink(String id,int remaining){Integer old=leases.get(id);if(old==null||remaining<0||remaining>old)return;if(remaining==0)leases.remove(id);else leases.put(id,remaining);}
    synchronized void release(String id){leases.remove(id);}
}
