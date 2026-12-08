package it.chewbecca.youtubeanalytics.thumbnail;

import org.springframework.core.io.ClassPathResource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class ThumbnailStyleReferences {
    private static final String DIRECTORY = "copertine/riferimenti-stile/";
    private static final List<String> NAMES = List.of(
            "IMG_6516.jpeg", "IMG_6548.jpeg", "IMG_6549.jpeg", "IMG_6550.jpeg",
            "IMG_6630.jpeg", "IMG_6729.jpeg", "IMG_6785.jpeg", "IMG_6786.jpeg",
            "IMG_6865.jpeg", "IMG_6903.jpeg");
    private static final int MAX_BYTES = 1_048_576;
    private ThumbnailStyleReferences() {}

    public static List<String> names() { return NAMES; }

    public static String preset() throws IOException {
        try (var in = new ClassPathResource("copertine/stile-chewbecca.txt").getInputStream()) {
            return new String(in.readNBytes(16_384), StandardCharsets.UTF_8);
        }
    }

    public static byte[] read(String name) throws IOException {
        if (!NAMES.contains(name)) throw new IllegalArgumentException("Riferimento non valido");
        try (var in = new ClassPathResource(DIRECTORY + name).getInputStream()) {
            byte[] bytes = in.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES || bytes.length < 4 ||
                    (bytes[0] & 255) != 255 || (bytes[1] & 255) != 216) {
                throw new IOException("Riferimento JPEG non valido");
            }
            return bytes;
        }
    }
}
