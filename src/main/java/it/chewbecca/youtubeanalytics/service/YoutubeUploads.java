package it.chewbecca.youtubeanalytics.service;

import it.chewbecca.youtubeanalytics.client.YouTubeDataClient;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.List;

/** Both list and single-video lookups must pass through the Spring cache proxy. */
@Service
class YoutubeUploads {
    private final YouTubeDataClient dataClient;
    YoutubeUploads(YouTubeDataClient dataClient) {
        this.dataClient = dataClient;
    }

    @Cacheable(cacheNames = "channelMetadata", sync = true)
    public YouTubeDataClient.ChannelMetadata channel(String channelId) {
        return dataClient.getChannel(channelId);
    }

    @Cacheable(cacheNames = "videoCatalog", sync = true)
    public List<YouTubeDataClient.VideoMetadata> videos(String channel, String playlist) {
        return List.copyOf(dataClient.getAllUploadedVideos(playlist));
    }
}
