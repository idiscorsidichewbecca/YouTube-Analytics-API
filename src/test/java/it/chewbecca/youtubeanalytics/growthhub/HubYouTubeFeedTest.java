package it.chewbecca.youtubeanalytics.growthhub;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.chewbecca.youtubeanalytics.client.YouTubeStudioClient;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class HubYouTubeFeedTest {
    private static final String CHANNEL="UCabcdefghijklmnopqrstuv";
    private static final Instant NOW=Instant.parse("2026-12-21T17:00:00Z");
    private static final String ID="abcdefghijk";
    private static byte[] xml(String body) {return body.getBytes(StandardCharsets.UTF_8);}
    @Test void parsesOnlyChannelEntriesAndDeduplicatesVideoIds() throws Exception {
        String entry="<entry><yt:videoId>"+ID+"</yt:videoId><yt:channelId>"+CHANNEL+
            "</yt:channelId><title>Nuova uscita</title><published>2026-12-21T16:00:00Z</published></entry>";
        String feed="<feed xmlns='http://www.w3.org/2005/Atom' xmlns:yt='http://www.youtube.com/xml/schemas/2015'>"+
            entry+entry+entry.replace(CHANNEL,"other").replace(ID,"zzzzzzzzzzz")+"</feed>";
        assertThat(HubYouTubeFeed.parse(xml(feed),CHANNEL)).containsExactly(
            new HubYouTubeFeed.Video(ID,"Nuova uscita",NOW.minusSeconds(3600)));
        assertThatThrownBy(()->HubYouTubeFeed.parse(xml("<!DOCTYPE feed [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><feed xmlns='http://www.w3.org/2005/Atom'>&x;</feed>"),CHANNEL))
            .isInstanceOf(Exception.class);
    }
    @Test void verifiesPublicAndNotUpcoming() throws Exception {
        var client=mock(YouTubeStudioClient.class);
        var feed=new HubYouTubeFeed(CHANNEL,client);
        var candidate=new HubYouTubeFeed.Video(ID,"Feed title",NOW.minusSeconds(120));
        var mapper=new ObjectMapper();
        var item=mapper.createObjectNode();
        item.put("id",ID);
        item.putObject("snippet").put("channelId",CHANNEL).put("title","Titolo reale").put("liveBroadcastContent","upcoming");
        item.putObject("status").put("privacyStatus","public");
        var root=mapper.createObjectNode();root.putArray("items").add(item);
        when(client.get(eq(YouTubeStudioClient.DATA),eq("videos"),anyMap())).thenReturn(root);
        assertThat(feed.verify(List.of(candidate),NOW)).isEmpty();
        ((com.fasterxml.jackson.databind.node.ObjectNode)item.path("snippet")).put("liveBroadcastContent","none");
        assertThat(feed.verify(List.of(candidate),NOW)).containsExactly(new HubYouTubeFeed.Video(ID,"Titolo reale",candidate.published()));
        ((com.fasterxml.jackson.databind.node.ObjectNode)item.path("status")).put("privacyStatus","unlisted");
        assertThat(feed.verify(List.of(candidate),NOW)).isEmpty();
    }
    @Test void onlyOptedInGalliDevicesReceiveNewPublications() {
        var since=OffsetDateTime.ofInstant(NOW.minusSeconds(3600),ZoneOffset.UTC);
        var newVideo=new HubYouTubeFeed.Video(ID,"Video",NOW.minusSeconds(60));
        var oldVideo=new HubYouTubeFeed.Video(ID,"Video",NOW.minusSeconds(7200));
        var galli=new HubPush.Target("device","matteo-galli","encrypted","REPORT,NEW_YOUTUBE_VIDEO",null,since);
        assertThat(HubPush.eligible(galli,newVideo)).isTrue();
        assertThat(HubPush.eligible(galli,oldVideo)).isFalse();
        assertThat(HubPush.eligible(new HubPush.Target("device","matteo-segalla","encrypted","NEW_YOUTUBE_VIDEO",null,since),newVideo)).isFalse();
        assertThat(HubPush.eligible(new HubPush.Target("device","matteo-galli","encrypted","REPORT",null,since),newVideo)).isFalse();
    }
}
