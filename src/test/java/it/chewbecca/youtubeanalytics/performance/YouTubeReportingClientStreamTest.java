package it.chewbecca.youtubeanalytics.performance;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class YouTubeReportingClientStreamTest {
    @Test void exactLimitRemainsReadable() throws IOException {
        var input=new YouTubeReportingClient.BoundedCsvInput(new ByteArrayInputStream(new byte[]{1,2,3}),3);
        assertThat(input.readAllBytes()).containsExactly(1,2,3);
        assertThat(input.read()).isEqualTo(-1);
    }
    @Test void oversizedPayloadIsRejected() {
        var input=new YouTubeReportingClient.BoundedCsvInput(new ByteArrayInputStream(new byte[]{1,2,3,4}),3);
        assertThatThrownBy(input::readAllBytes).isInstanceOf(IOException.class).hasMessageContaining("Dimensione CSV");
    }
}
