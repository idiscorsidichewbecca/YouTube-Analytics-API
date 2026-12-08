package it.chewbecca.youtubeanalytics.growthhub;

import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

@Component
public class GrowthHubMemoryGuard {
    private boolean paused;

    /** Container memory is not synonymous with Java heap. If unavailable, use a conservative heap fallback. */
    public synchronized boolean available() {
        double ratio=ratio("/sys/fs/cgroup/memory.current","/sys/fs/cgroup/memory.max");
        if(Double.isNaN(ratio)) ratio=ratio("/sys/fs/cgroup/memory/memory.usage_in_bytes","/sys/fs/cgroup/memory/memory.limit_in_bytes");
        if(Double.isNaN(ratio)) {
            var runtime=Runtime.getRuntime();
            ratio=(runtime.totalMemory()-runtime.freeMemory())/(double)runtime.maxMemory();
        }
        if(ratio>=.80)paused=true;
        else if(ratio<=.70)paused=false;
        return !paused;
    }
    private double ratio(String used,String limit) {
        try {
            long l=Long.parseLong(Files.readString(Path.of(limit)).strip());
            long u=Long.parseLong(Files.readString(Path.of(used)).strip());
            return l>0&&l<(1L<<55)&&u>=0?u/(double)l:Double.NaN;
        }catch(Exception e){return Double.NaN;}
    }
}
