package it.chewbecca.youtubeanalytics.thumbnail;

import org.junit.jupiter.api.Test;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import static org.assertj.core.api.Assertions.*;

class ThumbnailStyleReferencesTest {
    @Test void allTenOriginalJpegsAreAvailableOnClasspath() throws Exception {
        assertThat(ThumbnailStyleReferences.names()).hasSize(10).doesNotHaveDuplicates();
        assertThat(ThumbnailStyleReferences.preset()).contains("16:9","conduttore");
        for (String name : ThumbnailStyleReferences.names()) {
            byte[] bytes = ThumbnailStyleReferences.read(name);
            assertThat(bytes.length).isBetween(1,1_048_576);
            try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(stream);
                assertThat(readers.hasNext()).isTrue();
                var reader = readers.next();
                try {
                    reader.setInput(stream);
                    assertThat(reader.getFormatName()).isEqualToIgnoringCase("jpeg");
                    assertThat(reader.getWidth(0)).isGreaterThan(0);
                    assertThat(reader.getHeight(0)).isGreaterThan(0);
                } finally { reader.dispose(); }
            }
        }
    }
    @Test void arbitraryClasspathReadsAreRejected() {
        assertThatThrownBy(()->ThumbnailStyleReferences.read("../application.yml"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
