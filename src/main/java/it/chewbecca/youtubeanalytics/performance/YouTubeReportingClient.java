package it.chewbecca.youtubeanalytics.performance;

import com.fasterxml.jackson.databind.JsonNode;
import it.chewbecca.youtubeanalytics.client.GoogleApiException;
import it.chewbecca.youtubeanalytics.client.YouTubeStudioClient;
import it.chewbecca.youtubeanalytics.growthhub.GrowthHubApiBudget;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.FilterInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static it.chewbecca.youtubeanalytics.client.YouTubeStudioClient.REPORTING;

@Component
public class YouTubeReportingClient {
    public static final String TYPE = "channel_reach_basic_a1";
    private static final int MAX_CSV_BYTES = 32 * 1024 * 1024;
    private final YouTubeStudioClient google;
    private final GoogleAccessTokenService tokens;
    private final RestClient downloader;

    public YouTubeReportingClient(YouTubeStudioClient google, GoogleAccessTokenService tokens,
                                  ObjectProvider<GrowthHubApiBudget> budget) {
        this.google = google;
        this.tokens = tokens;
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(45));
        this.downloader = RestClient.builder().requestFactory((uri, method) -> {
            budget.ifAvailable(guard -> guard.reserve(uri, method));
            return factory.createRequest(uri, method);
        }).build();
    }

    public boolean supports(String type) {
        return all("reportTypes", "reportTypes").stream().anyMatch(item -> type.equals(item.path("id").asText()));
    }

    public List<String> jobs(String type) {
        return all("jobs", "jobs").stream().filter(item -> type.equals(item.path("reportTypeId").asText())
                        && item.path("expireTime").asText("").isBlank())
                .map(item -> item.path("id").asText()).sorted().toList();
    }

    public String createJob(String type) {
        return google.write(REPORTING, "jobs", Map.of(), Map.of("reportTypeId", type,
                "name", "Chewbecca Studio - " + type), false, null).path("id").asText();
    }

    public List<Report> reports(String job) {
        if (!job.matches("[A-Za-z0-9_-]+")) throw new IllegalArgumentException("ID reporting job non valido");
        return all("jobs/" + job + "/reports", "reports").stream().map(node -> {
            Instant start = Instant.parse(node.path("startTime").asText());
            Instant end = Instant.parse(node.path("endTime").asText());
            if (!Duration.between(start, end).equals(Duration.ofDays(1))) {
                throw new IllegalStateException("Intervallo report reach inatteso");
            }
            return new Report(node.path("id").asText(), start.atOffset(ZoneOffset.ofHours(-8)).toLocalDate(),
                    Instant.parse(node.path("createTime").asText()), node.path("downloadUrl").asText());
        }).toList();
    }

    public List<ReachCsv.VideoDay> download(String channel, Report report) {
        return download(report, reader -> ReachCsv.read(reader, channel, report.day()));
    }

    public List<EndScreenReportingRepository.VideoDay> downloadEndScreens(String channel, Report report) {
        return download(report, reader -> EndScreenReportingRepository.parse(reader, channel, report.day()));
    }

    List<ExtendedReportingCsv.ReachRow> downloadSegmentedReach(String channel, Report report) {
        return download(report, reader -> ExtendedReportingCsv.reach(reader, channel, report.day()));
    }

    List<ExtendedReportingCsv.SubtitleRow> downloadSubtitles(String channel, Report report) {
        return download(report, reader -> ExtendedReportingCsv.subtitles(reader, channel, report.day()));
    }

    List<Report> latestReports(List<String> jobs) {
        var newest = new TreeMap<LocalDate, Report>();
        var order = Comparator.comparing(Report::created).thenComparing(Report::id);
        for (var job : jobs) {
            for (var report : reports(job)) {
                newest.merge(report.day(), report, (previous, current) ->
                        order.compare(previous, current) >= 0 ? previous : current);
            }
        }
        return List.copyOf(newest.values());
    }

    private <T> T download(Report report, CsvDecoder<T> decoder) {
        URI url = URI.create(report.url());
        if (!"https".equals(url.getScheme()) || !"youtubereporting.googleapis.com".equals(url.getHost())
                || url.getRawUserInfo() != null || (url.getPort() != -1 && url.getPort() != 443)) {
            throw new IllegalStateException("URL di download Reporting API inatteso");
        }
        return downloader.get().uri(url).headers(h -> h.setBearerAuth(tokens.getValidAccessToken()))
                .exchange((request, response) -> {
                    if (!response.getStatusCode().is2xxSuccessful()) {
                        throw new GoogleApiException(response.getStatusCode().value(), "YouTube Reporting CSV", "");
                    }
                    try (var input = response.getBody()) {
                        var bounded=new BoundedCsvInput(input,MAX_CSV_BYTES);
                        return decoder.decode(new InputStreamReader(bounded,StandardCharsets.UTF_8));
                    } catch (IOException error) {
                        throw new UncheckedIOException(error);
                    }
                });
    }

    /** Enforce the previous byte cap without retaining a full report in heap. */
    static final class BoundedCsvInput extends FilterInputStream {
        private long remaining;
        BoundedCsvInput(InputStream input,long limit) { super(input);remaining=limit; }
        @Override public int read() throws IOException {
            int value=in.read();
            if(value<0)return -1;
            if(remaining==0)throw new IOException("Dimensione CSV eccessiva");
            remaining--;return value;
        }
        @Override public int read(byte[] b,int off,int len) throws IOException {
            java.util.Objects.checkFromIndexSize(off,len,b.length);
            if(len==0)return 0;
            int n=in.read(b,off,(int)Math.min(len,remaining+1));
            if(n<0)return -1;
            if(n>remaining)throw new IOException("Dimensione CSV eccessiva");
            remaining-=n;return n;
        }
        @Override public long skip(long n) throws IOException {
            if(n<=0)return 0;
            long skipped=super.skip(Math.min(n,remaining));remaining-=skipped;return skipped;
        }
        @Override public boolean markSupported(){return false;}
        @Override public synchronized void reset() throws IOException {throw new IOException("mark/reset non supportato");}
    }

    private List<JsonNode> all(String path, String key) {
        List<JsonNode> result = new ArrayList<>();
        Map<String, Object> query = new HashMap<>(Map.of("pageSize", 100));
        String page;
        do {
            JsonNode response = google.get(REPORTING, path, query);
            response.path(key).forEach(result::add);
            page = response.path("nextPageToken").asText(null);
            if (page != null) query.put("pageToken", page);
        } while (page != null && !page.isBlank());
        return result;
    }

    @FunctionalInterface
    private interface CsvDecoder<T> {
        T decode(java.io.Reader reader) throws IOException;
    }

    public record Report(String id, LocalDate day, Instant created, String url) {}
}
