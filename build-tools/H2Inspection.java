import java.nio.file.*;
import java.sql.*;
import java.util.*;

public class H2Inspection {
    public static void main(String[] args) throws Exception {
        String base = "/var/data/chewbecca-youtube";
        String url = System.getenv("SPRING_DATASOURCE_URL");
        if (url == null || !url.split(";")[0].equals("jdbc:h2:file:" + base)) return;
        Path file = Path.of(base + ".mv.db");
        if (!Files.exists(file) && Files.exists(Path.of("/var/data/h2-preserve-13823904794598194425/incomplete.mv.db"))) return;
        if (!Files.isRegularFile(file) || Files.size(file) == 0)
            throw new IllegalStateException("Expected persistent H2 file missing");
        System.out.println("H2 disk free=" + Files.getFileStore(file).getUsableSpace());
        try (var paths = Files.walk(file.getParent(), 5)) {
            for (Path path : paths.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).toList()) {
                String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                if (path.toString().contains("/h2-preserve-")) continue;
                if (name.matches(".*(\\.db|\\.sql|\\.zip|\\.bak|\\.gz|\\.backup|\\.old|\\.dump)$"))
                    System.out.println("H2 candidate type=" + name.substring(name.lastIndexOf('.')+1) + " bytes=" + Files.size(path) + " modified=" + Files.getLastModifiedTime(path));
            }
        }
        Path dir = Path.of("/var/data/h2-preserve-13823904794598194425");
        if (!Files.isDirectory(dir) || Files.exists(dir.resolve("incomplete.mv.db"))) return;
        if (!Files.isRegularFile(dir.resolve("before.mv.db"))) throw new IllegalStateException("Missing preserved copy");

        try (var db = DriverManager.getConnection("jdbc:h2:file:" + base + ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r",
                 System.getenv("SPRING_DATASOURCE_USERNAME"),System.getenv("SPRING_DATASOURCE_PASSWORD"));
             var st = db.createStatement()) {
            List<String> tables = new ArrayList<>();
            try (var rs = st.executeQuery("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='PUBLIC' AND TABLE_TYPE='BASE TABLE' ORDER BY TABLE_NAME")) {
                while(rs.next()) tables.add(rs.getString(1));
            }
            System.out.println("H2 inspection PUBLIC tables=" + tables.size());
            if (!new HashSet<>(tables).equals(Set.of("META_CREDENTIALS","SHORT_PUBLICATION_DRAFTS","SHORT_PUBLICATION_DRAFTS_COPY_4_8","TELEGRAM_CONVERSATIONS","YOUTUBE_CREDENTIALS","flyway_schema_history"))) throw new IllegalStateException("H2 state changed, stopping");
            for (String name : tables) {
                if (!name.matches("[a-zA-Z0-9_]+")) continue;
                try (var rs = st.executeQuery("SELECT COUNT(*) FROM PUBLIC." + st.enquoteIdentifier(name,true))) {
                    rs.next();
                    if (!name.equals("flyway_schema_history") && rs.getLong(1) != 0) throw new IllegalStateException("Nonempty H2, stopping");
                }
            }
        }
        Files.move(file, dir.resolve("incomplete.mv.db"), StandardCopyOption.ATOMIC_MOVE);
        System.out.println("H2 isolated empty incomplete schema; initializing fresh persistent file");
    }
}
