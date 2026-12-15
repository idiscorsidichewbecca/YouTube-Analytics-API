package it.chewbecca.youtubeanalytics.growthhub;

import it.chewbecca.youtubeanalytics.client.GoogleApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(name = "app.growth-hub.enabled", havingValue = "true")
public class GrowthHubApiBudget {
    @org.springframework.beans.factory.annotation.Autowired
    private StudioPerformance performance;
    private static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");
    private static final String DATA_PATH = "/youtube/v3/";
    private final GrowthHubStore store;
    private final Clock clock;
    private final int dataLimit;
    private final int dataReserve;
    private final int analyticsLimit;
    private final int analyticsReserve;
    private final int reportingLimit;
    private final int searchLimit;
    private final int uploadLimit;
    private final int metaLimit;
    private final int metaReserve;
    private final ThreadLocal<Boolean> approvedExecution = new ThreadLocal<>();
    private final ThreadLocal<Boolean> metaCollection = new ThreadLocal<>();

    public GrowthHubApiBudget(GrowthHubStore store, Clock clock,
            @Value("${app.growth-hub.api-budget.data-units:4000}") int dataLimit,
            @Value("${app.growth-hub.api-budget.data-reserve:1000}") int dataReserve,
            @Value("${app.growth-hub.api-budget.analytics-requests:450}") int analyticsLimit,
            @Value("${app.growth-hub.api-budget.analytics-reserve:75}") int analyticsReserve,
            @Value("${app.growth-hub.api-budget.reporting-requests:160}") int reportingLimit,
            @Value("${app.growth-hub.api-budget.search-requests:25}") int searchLimit,
            @Value("${app.growth-hub.api-budget.upload-requests:25}") int uploadLimit,
            @Value("${app.growth-hub.api-budget.meta-requests:180}") int metaLimit,
            @Value("${app.growth-hub.api-budget.meta-reserve:40}") int metaReserve) {
        if (dataLimit <= 0 || dataReserve < 0 || dataReserve >= dataLimit
                || analyticsLimit <= 0 || analyticsReserve < 0 || analyticsReserve >= analyticsLimit
                || reportingLimit <= 0 || searchLimit <= 0 || uploadLimit <= 0
                || metaLimit <= 0 || metaReserve < 0 || metaReserve >= metaLimit) {
            throw new IllegalArgumentException("I limiti API devono essere positivi e le riserve inferiori ai limiti corrispondenti");
        }
        this.store = store;
        this.clock = clock;
        this.dataLimit = dataLimit;
        this.dataReserve = dataReserve;
        this.analyticsLimit = analyticsLimit;
        this.analyticsReserve = analyticsReserve;
        this.reportingLimit = reportingLimit;
        this.searchLimit = searchLimit;
        this.uploadLimit = uploadLimit;
        this.metaLimit = metaLimit;
        this.metaReserve = metaReserve;
    }

    /** Charge once before each dispatch, including retries. No refund for an ambiguous network result. */
    public void reserve(URI uri, HttpMethod method) {
        var charge = charge(uri, method);
        if (charge == null) return;
        boolean approved = Boolean.TRUE.equals(approvedExecution.get());
        if (charge.bucket() == Bucket.META && !approved && !Boolean.TRUE.equals(metaCollection.get())) return;
        var day = day();
        boolean ordinaryRead = HttpMethod.GET.equals(method) && !approved;
        int limit = ordinaryRead ? standardLimit(charge.bucket()) : limit(charge.bucket());
        if (!store.reserveApiBudget(day, charge.bucket().name(), charge.units(), limit)) {
            throw new Deferred(charge.bucket(), nextReset(day));
        }
        if (performance != null) performance.charged();
    }

    void withinApprovedExecution(Runnable action) {
        approvedExecution.set(true);
        try {
            action.run();
        } finally {
            approvedExecution.remove();
        }
    }

    public <T> T withinMetaCollection(Supplier<T> request) {
        if (Boolean.TRUE.equals(metaCollection.get())) return request.get();
        metaCollection.set(true);
        try {
            return request.get();
        } finally {
            metaCollection.remove();
        }
    }

    public Snapshot snapshot() {
        var day = day();
        var used = store.apiUsage(day);
        List<Usage> usage = Arrays.stream(Bucket.values()).map(bucket -> new Usage(bucket, used.getOrDefault(bucket.name(), 0),
                limit(bucket), standardLimit(bucket))).toList();
        return new Snapshot(day, nextReset(day), usage);
    }

    private LocalDate day() {
        return clock.instant().atZone(PACIFIC).toLocalDate();
    }

    OffsetDateTime nextReset() {
        return nextReset(day());
    }

    static OffsetDateTime nextReset(LocalDate day) {
        return day.plusDays(1).atStartOfDay(PACIFIC).toOffsetDateTime();
    }

    private int standardLimit(Bucket bucket) {
        return switch (bucket) {
            case DATA -> dataLimit - dataReserve;
            case ANALYTICS -> analyticsLimit - analyticsReserve;
            case META -> metaLimit - metaReserve;
            default -> limit(bucket);
        };
    }

    private int limit(Bucket bucket) {
        return switch (bucket) {
            case DATA -> dataLimit;
            case ANALYTICS -> analyticsLimit;
            case REPORTING -> reportingLimit;
            case SEARCH -> searchLimit;
            case UPLOAD -> uploadLimit;
            case META -> metaLimit;
        };
    }

    static Charge charge(URI uri, HttpMethod method) {
        String host = uri.getHost();
        if (("graph.facebook.com".equals(host) || "graph.instagram.com".equals(host))
                && !uri.getPath().contains("/oauth/") && !uri.getPath().endsWith("/debug_token"))
            return new Charge(Bucket.META, 1);
        if ("youtubeanalytics.googleapis.com".equals(host)) return new Charge(Bucket.ANALYTICS, 1);
        if ("youtubereporting.googleapis.com".equals(host)) return new Charge(Bucket.REPORTING, 1);
        if (!"www.googleapis.com".equals(host)) return null;

        String path = uri.getPath();
        if (path.startsWith("/upload" + DATA_PATH)) path = path.substring("/upload".length());
        if (!path.startsWith(DATA_PATH)) return null;
        String endpoint = path.substring(DATA_PATH.length());
        boolean read = HttpMethod.GET.equals(method);
        if (read && endpoint.equals("search")) return new Charge(Bucket.SEARCH, 1);
        if (HttpMethod.POST.equals(method) && endpoint.equals("videos")) return new Charge(Bucket.UPLOAD, 1);
        if (endpoint.equals("captions")) {
            int units = read ? 50 : HttpMethod.PUT.equals(method) ? 450 : 400;
            return new Charge(Bucket.DATA, units);
        }
        if (endpoint.startsWith("captions/")) {
            int units = read ? 200 : HttpMethod.DELETE.equals(method) ? 50 : 450;
            return new Charge(Bucket.DATA, units);
        }
        return new Charge(Bucket.DATA, read ? 1 : 50);
    }

    enum Bucket { DATA, ANALYTICS, REPORTING, SEARCH, UPLOAD, META }
    record Charge(Bucket bucket, int units) {}
    record Usage(Bucket bucket, int used, int limit, int standardLimit) {}
    record Snapshot(LocalDate quotaDay, OffsetDateTime resetAt, List<Usage> buckets) {}

    /** This request was rejected locally, before any provider mutation could occur. */
    public static final class Deferred extends GoogleApiException {
        private final OffsetDateTime retryAt;
        private final Bucket bucket;

        Deferred(Bucket bucket, OffsetDateTime retryAt) {
            super(429, "budget API", "");
            this.bucket = bucket;
            this.retryAt = retryAt;
        }

        @Override public String getMessage() {
            return "Budget API locale " + bucket + " esaurito fino a " + retryAt;
        }

        public OffsetDateTime retryAt() {
            return retryAt;
        }
    }
}
