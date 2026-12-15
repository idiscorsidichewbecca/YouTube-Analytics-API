package it.chewbecca.youtubeanalytics.performance;

import io.micrometer.core.instrument.MeterRegistry;
import it.chewbecca.youtubeanalytics.service.YoutubeCatalogService;
import it.chewbecca.youtubeanalytics.exception.YoutubeNotConnectedException;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

@Service
public class ReachCollector {
    private static final Logger log = LoggerFactory.getLogger(ReachCollector.class);
    private final YouTubeReportingClient reporting;
    private final ReachRepository reach;
    private final GoogleAccessTokenService tokens;
    private final YoutubeCatalogService data;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final boolean enabled;
    private final boolean allowJobCreation;
    private volatile Status last = new Status("NOT_RUN", null, null, null, null, 0);

    public ReachCollector(YouTubeReportingClient reporting, ReachRepository reach, GoogleAccessTokenService tokens,
                          YoutubeCatalogService data, Clock clock, MeterRegistry metrics,
                          @Value("${app.performance.reporting-enabled:false}") boolean enabled,
                          @Value("${app.performance.reporting-create-job:false}") boolean allowJobCreation) {
        this.reporting = reporting;
        this.reach = reach;
        this.tokens = tokens;
        this.data = data;
        this.clock = clock;
        this.metrics = metrics;
        this.enabled = enabled;
        this.allowJobCreation = allowJobCreation;
    }

    @Scheduled(cron = "${app.performance.reporting-cron:0 20 */6 * * *}", zone = "Europe/Rome")
    public synchronized void collect() {
        if (!enabled) return;
        performance.measure("Impressioni", () -> { collectEnabled(); return null; });
    }

    @org.springframework.beans.factory.annotation.Autowired
    private it.chewbecca.youtubeanalytics.growthhub.StudioPerformance performance;

    private void collectEnabled() {
        Instant now = clock.instant();
        String channel = null;
        int imported = 0;
        try {
            var credential = tokens.requireCredential();
            channel = credential.getChannelId();
            var jobs = reporting.jobs(YouTubeReportingClient.TYPE);
            if (jobs.isEmpty()) {
                if (!reporting.supports(YouTubeReportingClient.TYPE)) {
                    last = new Status("REPORT_TYPE_UNAVAILABLE", channel, now, null, null, 0);
                    return;
                }
                if (!allowJobCreation) {
                    last = new Status("JOB_CREATION_DISABLED", channel, now, null, null, 0);
                    return;
                }
                String job = reporting.createJob(YouTubeReportingClient.TYPE);
                last = new Status("WAITING_FOR_REPORTS", channel, now, job, null, 0);
                return;
            }
            var newest = reporting.latestReports(jobs);
            String owner = channel;
            var existing = data.ownedIds(owner, credential.getUploadsPlaylistId());
            for (var report : newest) {
                if (reach.isCurrent(channel, report.day(), report.created(), report.id())) continue;
                reporting.consume(report, reader -> {
                    reach.importCsv(owner, report, now, reader, existing, () -> {
                        if (!owner.equals(tokens.requireCredential().getChannelId()))
                            throw new IllegalStateException("Il canale OAuth è cambiato durante il download");
                    });
                    return null;
                });
                imported++;
            }
            reach.removeMissingVideos(channel, existing);
            reach.verified(channel, now);
            last = new Status(newest.isEmpty() ? "WAITING_FOR_REPORTS" : "OK", channel,
                    now, String.join(",", jobs), newest.isEmpty() ? null : newest.getLast().day(), imported);
            metrics.counter("chewbecca.performance.reporting.imported").increment(imported);
            log.info("reach_import result={} days_imported={}", last.state(), imported);
        } catch (YoutubeNotConnectedException error) {
            last = new Status("YOUTUBE_NOT_CONNECTED", channel, now, null, null, imported);
        } catch (RuntimeException error) {
            last = new Status("ERROR", channel, now, null, null, imported);
            metrics.counter("chewbecca.performance.reporting.errors").increment();
            log.warn("reach_import result=ERROR days_imported={} exception={}", imported, error.getClass().getSimpleName());
        }
    }

    public Status status(String channel) {
        if (!enabled) return new Status("DISABLED", null, null, null, null, 0);
        return Objects.equals(last.channel(), channel) ? last : new Status("NOT_RUN", channel, null, null, null, 0);
    }

    public record Status(String state, String channel, Instant checkedAt, String jobId, LocalDate latestDay,
                         int importedOnLastRun) {}
}
