package it.chewbecca.youtubeanalytics.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.Map;
import it.chewbecca.youtubeanalytics.client.YouTubeAnalyticsClient.PerformanceKey;

@Configuration(proxyBeanMethods = false)
public class StudioCacheConfig {
    @Bean
    CaffeineCacheManager cacheManager() {
        var manager = new CaffeineCacheManager();
        manager.setAllowNullValues(false);
        manager.setCaffeine(Caffeine.newBuilder().maximumSize(32).expireAfterWrite(Duration.ofMinutes(5)).recordStats());
        register(manager, "videoCatalog", Duration.ofMinutes(30), 1);
        register(manager, "channelMetadata", Duration.ofHours(6), 1);
        register(manager, "shortPublishingRecommendation", Duration.ofMinutes(5), 1);
        register(manager, "thumbnailAudit", Duration.ofMinutes(5), 1);
        for (String name : new String[]{"recentPerformance", "historicPerformance"}) {
            // Bound both the video list in each key and the cached result set.
            manager.registerCustomCache(name, Caffeine.newBuilder()
                    .expireAfterWrite(name.equals("recentPerformance") ? Duration.ofMinutes(15) : Duration.ofHours(6))
                    .maximumWeight(6000)
                    .weigher((Object key, Object value) -> Math.max(100, Math.max(
                            ((PerformanceKey) key).ids().size(), ((Map<?, ?>) value).size())))
                    .recordStats().build());
        }
        return manager;
    }

    private static void register(CaffeineCacheManager manager, String name, Duration ttl, int size) {
        manager.registerCustomCache(name, Caffeine.newBuilder().maximumSize(size).expireAfterWrite(ttl).recordStats().build());
    }
}
