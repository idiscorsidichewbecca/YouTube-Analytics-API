package it.chewbecca.youtubeanalytics.service;

import it.chewbecca.youtubeanalytics.client.YouTubeDataClient;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class YoutubeCatalogService {

    private final GoogleAccessTokenService accessTokenService;
    private final YoutubeUploads uploads;

    public YoutubeCatalogService(GoogleAccessTokenService accessTokenService,
                                 YoutubeUploads uploads) {
        this.uploads = uploads;
        this.accessTokenService = accessTokenService;
    }

    public YouTubeDataClient.ChannelMetadata channel() {
        String channelId = accessTokenService.requireCredential().getChannelId();
        return uploads.channel(channelId);
    }

    public List<YouTubeDataClient.VideoMetadata> videos() {
        var credential = accessTokenService.requireCredential();
        return uploads.videos(credential.getChannelId(), credential.getUploadsPlaylistId());
    }

    /** Bind cleanup of reporting rows to the same owner used to read the upload list. */
    public java.util.Set<String> ownedIds(String channel, String playlist) {
        var videos = uploads.videos(channel, playlist);
        var current = accessTokenService.requireCredential();
        if (!channel.equals(current.getChannelId()) || !playlist.equals(current.getUploadsPlaylistId()))
            throw new IllegalStateException("Canale cambiato durante la lettura del catalogo");
        var owned = videos.stream().filter(video -> video.available() && channel.equals(video.channelId()))
                .map(YouTubeDataClient.VideoMetadata::videoId).collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (owned.isEmpty()) throw new IllegalStateException("Catalogo vuoto, report precedenti conservati");
        return owned;
    }

    public YouTubeDataClient.VideoMetadata video(String videoId) {
        return videos().stream()
                .filter(video -> video.videoId().equals(videoId))
                .findFirst()
                .orElse(null);
    }
}
