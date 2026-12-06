package app.linkdrop;
import java.util.*;

/** Bounded, FIFO per-stage admission. One job owns at most one stage at a time.
 * All methods are short synchronized operations; no I/O or callbacks under the lock.
 */
final class Pipeline {
    enum Stage { MATCH, DOWNLOAD, FINISH }
    private static final class Job {
        Stage stage;
        boolean held, blocked;
    }
    private final Map<String,Job> jobs=new LinkedHashMap<>();
    private final EnumMap<Stage,LinkedHashSet<String>> waiting=new EnumMap<>(Stage.class);
    Pipeline(){for(Stage stage:Stage.values())waiting.put(stage,new LinkedHashSet<>());}
    static int capacity(int slots){return slots<=1?1:Math.min(5,slots)+4;}
    synchronized void register(String id){
        if(jobs.containsKey(id))throw new IllegalStateException("Duplicate pipeline job");
        jobs.put(id,new Job());
    }
    synchronized boolean request(String id,Stage stage){
        Job j=jobs.get(id);
        if(j==null||j.blocked)return false;
        clearWaiting(id,j);
        j.stage=stage;j.held=false;waiting.get(stage).add(id);
        return true;
    }
    synchronized boolean blocked(String id){Job j=jobs.get(id);return j==null||j.blocked;}
    synchronized int count(Stage stage){
        int n=0;for(Job j:jobs.values())if(j.held&&j.stage==stage)n++;return n;
    }
    private int limit(Stage stage,int slots){return stage==Stage.DOWNLOAD?slots:Math.min(2,slots);}
    synchronized boolean tryEnter(String id,Stage stage,int slots){
        Job j=jobs.get(id);
        if(j==null||j.blocked||j.stage!=stage||j.held)return false;
        slots=Math.max(1,Math.min(5,slots));
        LinkedHashSet<String> queue=waiting.get(stage);
        if(queue.isEmpty()||!queue.iterator().next().equals(id)||count(stage)>=limit(stage,slots))return false;
        if(slots==1){
            for(Job other:jobs.values())if(other.held)return false;
            // Drain already downloaded files before starting more network work.
            if(stage!=Stage.FINISH&&!waiting.get(Stage.FINISH).isEmpty())return false;
            if(stage==Stage.MATCH&&!waiting.get(Stage.DOWNLOAD).isEmpty())return false;
        }
        queue.remove(id);j.held=true;return true;
    }
    private void clearWaiting(String id,Job j){if(j.stage!=null)waiting.get(j.stage).remove(id);}
    synchronized void remove(String id){Job j=jobs.remove(id);if(j!=null)clearWaiting(id,j);}
    /** Stop prepared and matching work after a real provider rate limit. Already
     * downloading jobs and local finalization may finish; no timer retries the batch. */
    synchronized List<String> blockPending(){return blockPending(id->true,id->true);}
    synchronized List<String> blockPending(java.util.function.Predicate<String> eligible,java.util.function.Predicate<String> started){
        List<String> result=new ArrayList<>();
        for(Map.Entry<String,Job> e:jobs.entrySet()){
            Job j=e.getValue();
            if(!eligible.test(e.getKey())||j.blocked||j.stage==Stage.FINISH||(j.stage==Stage.DOWNLOAD&&j.held&&started.test(e.getKey())))continue;
            j.blocked=true;clearWaiting(e.getKey(),j);result.add(e.getKey());
        }
        return result;
    }
}
