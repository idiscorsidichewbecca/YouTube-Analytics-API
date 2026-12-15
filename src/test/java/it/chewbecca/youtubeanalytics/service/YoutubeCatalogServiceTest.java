package it.chewbecca.youtubeanalytics.service;

import it.chewbecca.youtubeanalytics.client.YouTubeDataClient;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import it.chewbecca.youtubeanalytics.oauth.YoutubeCredential;
import org.junit.jupiter.api.Test;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class YoutubeCatalogServiceTest {
    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    static class CacheConfig {}

    @Test
    void listAndDetailShareOneLoadUntilOAuthEvictsTheCatalog() {
        var client = mock(YouTubeDataClient.class);
        var tokens = mock(GoogleAccessTokenService.class);
        var credential = mock(YoutubeCredential.class);
        when(tokens.requireCredential()).thenReturn(credential);
        when(credential.getUploadsPlaylistId()).thenReturn("uploads");
        var first = YouTubeDataClient.VideoMetadata.unavailable("one", "One", Instant.EPOCH);
        var second = YouTubeDataClient.VideoMetadata.unavailable("two", "Two", Instant.EPOCH);
        when(client.getAllUploadedVideos("uploads")).thenReturn(List.of(first)).thenReturn(List.of(second));

        try (var context = new AnnotationConfigApplicationContext()) {
            var caches = new CaffeineCacheManager();
            context.registerBean(CaffeineCacheManager.class, () -> caches);
            context.registerBean(YouTubeDataClient.class, () -> client);
            context.registerBean(GoogleAccessTokenService.class, () -> tokens);
            context.register(CacheConfig.class, YoutubeUploads.class, YoutubeCatalogService.class);
            context.refresh();
            var catalog = context.getBean(YoutubeCatalogService.class);
            assertThat(catalog.video("one")).isEqualTo(first);
            assertThat(catalog.videos()).containsExactly(first);
            assertThat(catalog.video("missing")).isNull();
            verify(client).getAllUploadedVideos("uploads");

            caches.getCache("videoCatalog").clear();
            assertThat(catalog.videos()).containsExactly(second);
            assertThat(catalog.video("one")).isNull();
            assertThat(catalog.video("two")).isEqualTo(second);
            verify(client, times(2)).getAllUploadedVideos("uploads");
        }
    }
}
