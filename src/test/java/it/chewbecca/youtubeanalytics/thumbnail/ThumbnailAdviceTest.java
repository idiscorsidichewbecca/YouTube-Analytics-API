package it.chewbecca.youtubeanalytics.thumbnail;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ThumbnailAdviceTest {
    private static final String ID = "FthFjOWsJ4I";
    @Test void acceptsOnlyMatchingYoutubeJpeg() {
        assertThat(ThumbnailService.checkedThumbnailUri(ID,"https://i.ytimg.com/vi/"+ID+"/hqdefault.jpg").getHost()).isEqualTo("i.ytimg.com");
        for(String url : java.util.List.of("http://i.ytimg.com/vi/"+ID+"/hqdefault.jpg",
                "https://i.ytimg.com.evil.example/vi/"+ID+"/hqdefault.jpg",
                "https://user@i.ytimg.com/vi/"+ID+"/hqdefault.jpg",
                "https://i.ytimg.com:8443/vi/"+ID+"/hqdefault.jpg",
                "https://i.ytimg.com/vi/AAAAAAAAAAA/hqdefault.jpg",
                "https://i.ytimg.com/vi/"+ID+"/../hqdefault.jpg"))
            assertThatThrownBy(()->ThumbnailService.checkedThumbnailUri(ID,url)).isInstanceOf(IllegalStateException.class);
    }
}
