package it.chewbecca.youtubeanalytics.service;

import it.chewbecca.youtubeanalytics.client.YouTubeDataClient;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.List;

/** Both list and single-video lookups must pass through the Spring cache proxy. */
@Service
class YoutubeUploads {
    private final YouTubeDataClient dataClient;
    private final GoogleAccessTokenService accessTokenService;

    YoutubeUploads(YouTubeDataClient dataClient, GoogleAccessTokenService accessTokenService) {
        this.dataClient = dataClient;
        this.accessTokenService = accessTokenService;
    }

    @Cacheable(cacheNames = "videoCatalog", sync = true)
    public List<YouTubeDataClient.VideoMetadata> videos() {
        String playlist = accessTokenService.requireCredential().getUploadsPlaylistId();
        return dataClient.getAllUploadedVideos(playlist);
    }
}
