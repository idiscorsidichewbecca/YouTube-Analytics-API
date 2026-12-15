package it.chewbecca.youtubeanalytics.growthhub;

import org.springframework.stereotype.Component;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;

@Component
public class GrowthHubMemoryGuard {
    private boolean paused, lightPaused;
    private long observedPeak;
    public synchronized long observedPeakBytes() { return observedPeak; }
    public record Snapshot(String source,long usedBytes,long limitBytes,double ratio,
                           long heapUsedBytes,long heapCommittedBytes,long heapMaxBytes,
                           long nonHeapUsedBytes,int threads,long gcCollections,long gcMillis,
                           boolean heavyAllowed,boolean lightAllowed) {}
    record Reading(String source,long used,long limit) {}

    /** Heavy work retains headroom; small operations have a separate, bounded admission gate. */
    public synchronized boolean available() { return snapshot().heavyAllowed(); }
    public synchronized boolean lightAvailable() { return snapshot().lightAllowed(); }
    public synchronized Snapshot snapshot() {
        var runtime=Runtime.getRuntime();
        var reading=read("/sys/fs/cgroup/memory.current","/sys/fs/cgroup/memory.max","cgroup-v2");
        if(reading==null)reading=read("/sys/fs/cgroup/memory/memory.usage_in_bytes","/sys/fs/cgroup/memory/memory.limit_in_bytes","cgroup-v1");
        long heapUsed=runtime.totalMemory()-runtime.freeMemory();
        if(reading==null)reading=new Reading("heap-fallback",heapUsed,runtime.maxMemory());
        observedPeak = Math.max(observedPeak, reading.used());
        double ratio=reading.used()/(double)reading.limit();
        paused=blocked(paused,ratio,.85,.78);
        lightPaused=blocked(lightPaused,ratio,.90,.85);
        var memory=ManagementFactory.getMemoryMXBean();
        var collectors=ManagementFactory.getGarbageCollectorMXBeans();
        return new Snapshot(reading.source(),reading.used(),reading.limit(),ratio,
                heapUsed,runtime.totalMemory(),runtime.maxMemory(),memory.getNonHeapMemoryUsage().getUsed(),
                ManagementFactory.getThreadMXBean().getThreadCount(),
                collectors.stream().mapToLong(c->Math.max(0,c.getCollectionCount())).sum(),
                collectors.stream().mapToLong(c->Math.max(0,c.getCollectionTime())).sum(),
                !paused&&!lightPaused,!lightPaused);
    }
    static boolean blocked(boolean previous,double ratio,double stop,double resume) {
        return ratio>=stop || (previous&&ratio>resume);
    }
    private Reading read(String used,String limit,String source) {
        try {
            long l=Long.parseLong(Files.readString(Path.of(limit)).strip());
            long u=Long.parseLong(Files.readString(Path.of(used)).strip());
            return l>0&&l<(1L<<55)&&u>=0?new Reading(source,u,l):null;
        }catch(Exception e){return null;}
    }
}
