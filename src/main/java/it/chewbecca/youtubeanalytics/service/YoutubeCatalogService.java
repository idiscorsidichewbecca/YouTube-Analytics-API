package it.chewbecca.youtubeanalytics.service;

import it.chewbecca.youtubeanalytics.client.YouTubeDataClient;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class YoutubeCatalogService {

    private final YouTubeDataClient dataClient;
    private final GoogleAccessTokenService accessTokenService;
    private final YoutubeUploads uploads;

    public YoutubeCatalogService(YouTubeDataClient dataClient, GoogleAccessTokenService accessTokenService,
                                 YoutubeUploads uploads) {
        this.uploads = uploads;
        this.dataClient = dataClient;
        this.accessTokenService = accessTokenService;
    }

    @Cacheable(cacheNames = "channelMetadata", sync = true)
    public YouTubeDataClient.ChannelMetadata channel() {
        String channelId = accessTokenService.requireCredential().getChannelId();
        return dataClient.getChannel(channelId);
    }

    public List<YouTubeDataClient.VideoMetadata> videos() {
        return uploads.videos();
    }

    public YouTubeDataClient.VideoMetadata video(String videoId) {
        return videos().stream()
                .filter(video -> video.videoId().equals(videoId))
                .findFirst()
                .orElse(null);
    }
}
