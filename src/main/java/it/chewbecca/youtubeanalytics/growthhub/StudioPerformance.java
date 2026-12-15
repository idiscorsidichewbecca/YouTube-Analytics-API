package it.chewbecca.youtubeanalytics.growthhub;

import com.github.benmanes.caffeine.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;

import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** Process-local diagnostics. Only fixed job/source names and numbers are retained. */
@Component
public class StudioPerformance {
    private final CacheManager caches;
    private final GrowthHubMemoryGuard memory;
    private final ThreadLocal<Counter> current = new ThreadLocal<>();
    private final Map<String, Run> runs = new ConcurrentHashMap<>();
    private final Map<String, String> errors = new ConcurrentHashMap<>();
    private volatile Cleanup cleanup;

    public StudioPerformance(CacheManager caches, GrowthHubMemoryGuard memory) {
        this.caches = caches;
        this.memory = memory;
    }

    private static class Counter { int calls; }
    public record Run(Instant finishedAt, long millis, int requests, long beforeBytes, long afterBytes) {}
    public record Cleanup(Instant at, int published, int expiredDrafts) {}

    void charged() {
        var counter = current.get();
        if (counter != null) counter.calls++;
    }

    void source(String name, String failure) {
        if (failure == null) errors.remove(name);
        else errors.put(name, failure);
    }

    public void cleaned(int published, int expiredDrafts) {
        cleanup = new Cleanup(Instant.now(), published, expiredDrafts);
    }

    public <T> T measure(String name, Supplier<T> action) {
        var parent = current.get();
        var counter = new Counter();
        long before = memory.snapshot().usedBytes();
        long start = System.nanoTime();
        current.set(counter);
        try {
            return action.get();
        } finally {
            if (parent == null) current.remove();
            else { parent.calls += counter.calls; current.set(parent); }
            runs.put(name, new Run(Instant.now(), (System.nanoTime() - start) / 1_000_000,
                    counter.calls, before, memory.snapshot().usedBytes()));
        }
    }

    Map<String, Object> status() {
        long hits = 0, requests = 0;
        for (String name : caches.getCacheNames()) {
            var cache = caches.getCache(name);
            if (cache != null && cache.getNativeCache() instanceof Cache<?, ?> nativeCache) {
                var stats = nativeCache.stats();
                hits += stats.hitCount();
                requests += stats.requestCount();
            }
        }
        var result = new TreeMap<String, Object>();
        result.put("peakBytes", memory.observedPeakBytes());
        result.put("cacheHits", hits);
        result.put("cacheRequests", requests);
        result.put("runs", new TreeMap<>(runs));
        result.put("errors", new TreeMap<>(errors));
        result.put("cleanup", cleanup);
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            double load = os.getProcessCpuLoad();
            if (load >= 0) result.put("cpu", load);
        }
        return result;
    }
}
