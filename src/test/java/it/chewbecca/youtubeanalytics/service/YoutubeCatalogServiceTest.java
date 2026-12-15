package it.chewbecca.youtubeanalytics.service;

import it.chewbecca.youtubeanalytics.client.YouTubeDataClient;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import it.chewbecca.youtubeanalytics.oauth.YoutubeCredential;
import org.junit.jupiter.api.Test;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;

import it.chewbecca.youtubeanalytics.config.StudioCacheConfig;
import it.chewbecca.youtubeanalytics.client.YouTubeAnalyticsClient;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ExpectedCount;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class YoutubeCatalogServiceTest {
    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    static class CacheConfig {}

    @Test
    void analyticsSeparatesChannelsAndDateRangesAndReusesEachBatch() {
        var tokens = mock(GoogleAccessTokenService.class);
        var credential = mock(YoutubeCredential.class);
        when(tokens.requireCredential()).thenReturn(credential);
        when(credential.getChannelId()).thenReturn("owner");
        when(tokens.getValidAccessToken()).thenReturn("test");
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(ExpectedCount.times(9), request -> {})
                .andRespond(withSuccess("{\"columnHeaders\":[],\"rows\":[]}", MediaType.APPLICATION_JSON));
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(CacheConfig.class, StudioCacheConfig.class, YouTubeAnalyticsClient.class);
            context.registerBean(GoogleAccessTokenService.class, () -> tokens);
            context.registerBean(RestClient.class, builder::build);
            context.refresh();
            var analytics = context.getBean(YouTubeAnalyticsClient.class);
            var today = LocalDate.now();
            var ids = List.of("test-video");
            for (var end : List.of(today, today.minusMonths(1))) {
                analytics.getAllVideoPerformance(ids, end.minusDays(7), end);
                analytics.getAllVideoPerformance(ids, end.minusDays(7), end);
            }
            var caches = context.getBean(CaffeineCacheManager.class);
            for (String name : List.of("recentPerformance", "historicPerformance")) {
                var cache = (com.github.benmanes.caffeine.cache.Cache<?, ?>) caches.getCache(name).getNativeCache();
                assertThat(cache.stats().hitCount()).isEqualTo(1);
            }
            when(credential.getChannelId()).thenReturn("new-owner");
            analytics.getAllVideoPerformance(ids, today.minusDays(7), today);
            server.verify();
        }
    }

    @Test
    void listAndDetailShareOneLoadUntilOAuthEvictsTheCatalog() {
        var client = mock(YouTubeDataClient.class);
        var tokens = mock(GoogleAccessTokenService.class);
        var credential = mock(YoutubeCredential.class);
        when(tokens.requireCredential()).thenReturn(credential);
        when(credential.getChannelId()).thenReturn("owner");
        when(credential.getUploadsPlaylistId()).thenReturn("uploads");
        var first = YouTubeDataClient.VideoMetadata.unavailable("one", "One", Instant.EPOCH);
        var second = YouTubeDataClient.VideoMetadata.unavailable("two", "Two", Instant.EPOCH);
        when(client.getAllUploadedVideos("uploads")).thenReturn(List.of(first)).thenReturn(List.of(second));

        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(StudioCacheConfig.class);
            context.registerBean(YouTubeDataClient.class, () -> client);
            context.registerBean(GoogleAccessTokenService.class, () -> tokens);
            context.register(CacheConfig.class, YoutubeUploads.class, YoutubeCatalogService.class);
            context.refresh();
            var caches = context.getBean(CaffeineCacheManager.class);
            var catalog = context.getBean(YoutubeCatalogService.class);
            var channel = mock(YouTubeDataClient.ChannelMetadata.class);
            when(client.getChannel("owner")).thenReturn(channel);
            assertThat(catalog.channel()).isSameAs(channel);
            assertThat(catalog.channel()).isSameAs(channel);
            verify(client).getChannel("owner");
            assertThat(catalog.video("one")).isEqualTo(first);
            assertThat(catalog.videos()).containsExactly(first);
            assertThat(catalog.video("missing")).isNull();
            verify(client).getAllUploadedVideos("uploads");
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> catalog.ownedIds("owner","uploads"))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("Catalogo vuoto");

            caches.getCache("videoCatalog").clear();
            assertThat(catalog.videos()).containsExactly(second);
            assertThat(catalog.video("one")).isNull();
            assertThat(catalog.video("two")).isEqualTo(second);
            verify(client, times(2)).getAllUploadedVideos("uploads");
        }
    }
}
