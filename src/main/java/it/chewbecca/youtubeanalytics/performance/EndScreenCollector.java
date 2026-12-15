package it.chewbecca.youtubeanalytics.performance;

import io.micrometer.core.instrument.MeterRegistry;
import it.chewbecca.youtubeanalytics.service.YoutubeCatalogService;
import it.chewbecca.youtubeanalytics.exception.YoutubeNotConnectedException;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;

@Component
public class EndScreenCollector {
    private static final Logger log = LoggerFactory.getLogger(EndScreenCollector.class);
    private final YouTubeReportingClient api;
    private final EndScreenReportingRepository store;
    private final GoogleAccessTokenService tokens;
    private final YoutubeCatalogService videos;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final boolean enabled;
    private final boolean allowJobCreation;

    public EndScreenCollector(YouTubeReportingClient api, EndScreenReportingRepository store,
                              GoogleAccessTokenService tokens, YoutubeCatalogService videos, Clock clock, MeterRegistry metrics,
                              @Value("${app.performance.end-screen-reporting-enabled:false}") boolean enabled,
                              @Value("${app.performance.reporting-create-job:false}") boolean allowJobCreation) {
        this.api = api;
        this.store = store;
        this.tokens = tokens;
        this.videos = videos;
        this.clock = clock;
        this.metrics = metrics;
        this.enabled = enabled;
        this.allowJobCreation = allowJobCreation;
    }

    @Scheduled(cron = "${app.performance.end-screen-reporting-cron:0 45 */6 * * *}", zone = "Europe/Rome")
    public synchronized void collect() {
        if (!enabled) return;
        performance.measure("Schermate finali", () -> { collectEnabled(); return null; });
    }

    @org.springframework.beans.factory.annotation.Autowired
    private it.chewbecca.youtubeanalytics.growthhub.StudioPerformance performance;

    private void collectEnabled() {
        try {
            var credential = tokens.requireCredential();
            var owner = credential.getChannelId();
            var type = EndScreenReportingRepository.TYPE;
            var jobs = api.jobs(type);
            if (jobs.isEmpty()) {
                if (allowJobCreation && api.supports(type)) api.createJob(type);
                return;
            }
            var current = videos.ownedIds(owner, credential.getUploadsPlaylistId());
            var newest = api.latestReports(jobs);
            for (var report : newest) {
                if (store.isCurrent(owner, report)) continue;
                var rows = api.downloadEndScreens(owner, report).stream()
                        .filter(row -> current.contains(row.videoId())).toList();
                if (!owner.equals(tokens.requireCredential().getChannelId())) {
                    throw new IllegalStateException("Il canale OAuth è cambiato durante il download");
                }
                store.replace(owner, report, clock.instant(), rows);
                metrics.counter("chewbecca.performance.end.screens.imported").increment();
            }
            store.verify(owner, current, clock.instant());
        } catch (YoutubeNotConnectedException ignored) {
            log.info("end_screen_import outcome=NOT_CONNECTED");
        } catch (RuntimeException error) {
            metrics.counter("chewbecca.performance.end.screens.errors").increment();
            log.warn("end_screen_import outcome=ERROR exception={}", error.getClass().getSimpleName());
        }
    }
}
