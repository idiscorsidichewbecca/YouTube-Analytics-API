import java.nio.file.*;
import java.sql.*;
import java.util.*;

public class H2Inspection {
    public static void main(String[] args) throws Exception {
        String base = "/var/data/chewbecca-youtube";
        String url = System.getenv("SPRING_DATASOURCE_URL");
        if (url == null || !url.split(";")[0].equals("jdbc:h2:file:" + base)) return;
        Path file = Path.of(base + ".mv.db");
        if (!Files.isRegularFile(file) || Files.size(file) == 0)
            throw new IllegalStateException("Expected persistent H2 file missing");
        Path dir = Files.createTempDirectory(file.getParent(), "h2-preserve-");
        Path copy = dir.resolve("before.mv.db");
        Files.copy(file, copy);
        if (Files.mismatch(file, copy) != -1) throw new IllegalStateException("H2 backup mismatch");
        System.out.println("H2 preserved " + copy + " bytes=" + Files.size(copy));
        try (var db = DriverManager.getConnection("jdbc:h2:file:" + dir.resolve("before") + ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r",
                 System.getenv("SPRING_DATASOURCE_USERNAME"),System.getenv("SPRING_DATASOURCE_PASSWORD"));
             var st = db.createStatement()) {
            List<String> tables = new ArrayList<>();
            try (var rs = st.executeQuery("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='PUBLIC' AND TABLE_TYPE='BASE TABLE' ORDER BY TABLE_NAME")) {
                while(rs.next()) tables.add(rs.getString(1));
            }
            System.out.println("H2 inspection PUBLIC tables=" + tables.size());
            for (String name : tables) {
                if (!name.matches("[a-zA-Z0-9_]+")) continue;
                try (var rs = st.executeQuery("SELECT COUNT(*) FROM PUBLIC." + st.enquoteIdentifier(name,true))) {
                    rs.next();
                    System.out.println("H2 inspection " + name + " rows=" + rs.getLong(1));
                }
            }
        }
    }
}
