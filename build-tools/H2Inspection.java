import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Read-only preflight for the existing persistent H2 volume. Never create or move a database. */
public class H2Inspection {
    public static void main(String[] args) throws Exception {
        String base = "/var/data/chewbecca-youtube";
        String url = System.getenv("SPRING_DATASOURCE_URL");
        if (url == null || !url.split(";")[0].equals("jdbc:h2:file:" + base)) return;
        Path trace = Path.of(base + ".trace.db");
        if (Files.isRegularFile(trace)) {
            System.out.println("H2 trace bytes=" + Files.size(trace));
            // Report only known failure categories. Trace lines may contain private data.
            Set<String> causes = new TreeSet<>();
            try (var lines = Files.lines(trace)) {
                lines.forEach(line -> {
                    for (String pattern : List.of("No space left on device", "MVStoreException",
                            "Database may be already in use", "File corrupted", "Disk quota exceeded",
                            "The database has been closed", "IO Exception", "Write failed"))
                        if (line.contains(pattern)) causes.add(pattern);
                });
                System.out.println("H2 trace categories=" + causes);
            } catch (java.io.IOException | java.io.UncheckedIOException ignored) {
                System.out.println("H2 trace unavailable");
            }
        }
        try (var db = DriverManager.getConnection("jdbc:h2:file:" + base + ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r",
                System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD"));
             var st = db.createStatement()) {
            for (String table : List.of("oauth2_authorization","oauth2_authorization_consent",
                    "mcp_retired_refresh_token","ig_reel_schedule","youtube_credentials",
                    "meta_credentials","community_reply_batch","community_reply_item","community_reply_claim")) {
                try (var rs = st.executeQuery("SELECT COUNT(*) FROM PUBLIC." + table)) {
                    rs.next();
                    System.out.println("H2 verified " + table + " rows=" + rs.getLong(1));
                }
            }
        }
    }
}
