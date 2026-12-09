package it.chewbecca.youtubeanalytics.growthhub;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static it.chewbecca.youtubeanalytics.growthhub.GrowthHubApiBudget.Bucket.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class GrowthHubApiBudgetTest {
    @Test
    void chargesYouTubeFamiliesAndTheirExpensiveMethodsSeparately() {
        assertCharge("https://www.googleapis.com/youtube/v3/videos?part=snippet", HttpMethod.GET, DATA, 1);
        assertCharge("https://www.googleapis.com/youtube/v3/videos?part=snippet", HttpMethod.PUT, DATA, 50);
        assertCharge("https://www.googleapis.com/upload/youtube/v3/thumbnails/set", HttpMethod.POST, DATA, 50);
        assertCharge("https://www.googleapis.com/youtube/v3/captions/track?tfmt=vtt", HttpMethod.GET, DATA, 200);
        assertCharge("https://www.googleapis.com/upload/youtube/v3/captions", HttpMethod.POST, DATA, 400);
        assertCharge("https://www.googleapis.com/youtube/v3/search", HttpMethod.GET, SEARCH, 1);
        assertCharge("https://www.googleapis.com/upload/youtube/v3/videos", HttpMethod.POST, UPLOAD, 1);
        assertCharge("https://youtubeanalytics.googleapis.com/v2/reports", HttpMethod.GET, ANALYTICS, 1);
        assertCharge("https://youtubereporting.googleapis.com/v1/media/report", HttpMethod.GET, REPORTING, 1);
        assertCharge("https://graph.facebook.com/v25.0/123/insights", HttpMethod.GET, META, 1);
        assertThat(GrowthHubApiBudget.charge(URI.create("https://graph.facebook.com/v25.0/oauth/access_token"), HttpMethod.GET)).isNull();
        assertThat(GrowthHubApiBudget.charge(URI.create("https://oauth2.googleapis.com/token"), HttpMethod.POST)).isNull();
    }

    @Test
    void ordinaryReadsCannotConsumeHeadroomForAnApprovedExecution() {
        var store = mock(GrowthHubStore.class);
        var clock = Clock.fixed(Instant.parse("2026-07-08T06:59:00Z"), ZoneOffset.UTC);
        var guard = new GrowthHubApiBudget(store, clock, 4000, 1000, 450, 75, 160, 25, 25, 180, 40);
        var videos = URI.create("https://www.googleapis.com/youtube/v3/videos?part=snippet");
        var day = LocalDate.of(2026, 7, 7);
        when(store.reserveApiBudget(day, "DATA", 1, 4000)).thenReturn(true);

        assertThatExceptionOfType(GrowthHubApiBudget.Deferred.class)
                .isThrownBy(() -> guard.reserve(videos, HttpMethod.GET))
                .satisfies(error -> assertThat(error.retryAt()).isEqualTo(OffsetDateTime.parse("2026-07-08T00:00:00-07:00")));
        guard.withinApprovedExecution(() -> guard.reserve(videos, HttpMethod.GET));
        assertThatThrownBy(() -> guard.reserve(videos, HttpMethod.GET)).isInstanceOf(GrowthHubApiBudget.Deferred.class);
        verify(store, times(2)).reserveApiBudget(day, "DATA", 1, 3000);
        verify(store).reserveApiBudget(day, "DATA", 1, 4000);
        var analytics = URI.create("https://youtubeanalytics.googleapis.com/v2/reports");
        when(store.reserveApiBudget(day, "ANALYTICS", 1, 450)).thenReturn(true);
        assertThatThrownBy(() -> guard.reserve(analytics, HttpMethod.GET)).isInstanceOf(GrowthHubApiBudget.Deferred.class);
        guard.withinApprovedExecution(() -> guard.reserve(analytics, HttpMethod.GET));
        verify(store).reserveApiBudget(day, "ANALYTICS", 1, 375);
        verify(store).reserveApiBudget(day, "ANALYTICS", 1, 450);
    }

    @Test
    void metaBudgetOnlyAppliesToGrowthHubCollectionAndApprovedActions() {
        var store = mock(GrowthHubStore.class);
        var clock = Clock.fixed(Instant.parse("2026-07-08T06:59:00Z"), ZoneOffset.UTC);
        var budget = new GrowthHubApiBudget(store, clock, 4000, 1000, 450, 75, 160, 25, 25, 180, 40);
        var uri = URI.create("https://graph.facebook.com/v25.0/123/insights");
        var day = LocalDate.of(2026, 7, 7);

        budget.reserve(uri, HttpMethod.GET);
        verifyNoInteractions(store);
        assertThatThrownBy(() -> budget.withinMetaCollection(() -> {
            budget.reserve(uri, HttpMethod.GET);
            return null;
        })).isInstanceOf(GrowthHubApiBudget.Deferred.class);
        verify(store).reserveApiBudget(day, "META", 1, 140);
        when(store.reserveApiBudget(day, "META", 1, 180)).thenReturn(true);
        budget.withinApprovedExecution(() -> budget.reserve(uri, HttpMethod.GET));
        verify(store).reserveApiBudget(day, "META", 1, 180);
    }

    private static void assertCharge(String uri, HttpMethod method, GrowthHubApiBudget.Bucket bucket, int units) {
        assertThat(GrowthHubApiBudget.charge(URI.create(uri), method)).isEqualTo(new GrowthHubApiBudget.Charge(bucket, units));
    }
}
