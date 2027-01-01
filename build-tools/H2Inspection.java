import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Restore only the identified broken image from a validated logical export of revision 139. */
public class H2Inspection {
    public static void main(String[] args) throws Exception {
        String base = "/var/data/chewbecca-youtube";
        String url = System.getenv("SPRING_DATASOURCE_URL");
        if (url == null || !url.split(";")[0].equals("jdbc:h2:file:" + base)) return;
        Path source=Path.of(base+".mv.db");
        Path dir=Path.of("/var/data/h2-rescue-20270101");
        Path backup=dir.resolve("original.mv.db");
        if(Files.size(source)==245760 && Files.isRegularFile(backup) && Files.mismatch(source,backup)==-1 &&
            java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(source)))
                .equals("0bbc6b7b27e5e1db78d0ebbb7ae08bdec32fec36a65007bf62c948864ce04a84")){
            try { restore(source,backup,dir); }
            catch(SQLException e){throw new IllegalStateException("Rescue SQL error "+e.getErrorCode()+" at "+Arrays.stream(e.getStackTrace()).filter(f->f.getClassName().equals("H2Inspection")).findFirst());}
        }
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

    static Connection open(Path p,String flags) throws SQLException {
        return DriverManager.getConnection("jdbc:h2:file:"+p+flags,System.getenv("SPRING_DATASOURCE_USERNAME"),System.getenv("SPRING_DATASOURCE_PASSWORD"));
    }
    static Map<String,List<String>> snapshot(Statement st) throws Exception {
        Map<String,List<String>> tables=new TreeMap<>();
        try(var rs=st.executeQuery("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='PUBLIC' AND TABLE_TYPE='BASE TABLE'")){
            while(rs.next())tables.put(rs.getString(1),new ArrayList<>());
        }
        if(tables.size()!=32)throw new IllegalStateException("Unexpected schema");
        for(var entry:tables.entrySet()){
            try(var rs=st.executeQuery("SELECT * FROM PUBLIC."+st.enquoteIdentifier(entry.getKey(),true))){
                var md=rs.getMetaData();
                while(rs.next()){
                    var hash=java.security.MessageDigest.getInstance("SHA-256");
                    for(int i=1;i<=md.getColumnCount();i++){
                        byte[] bytes;
                        switch(md.getColumnType(i)){
                            case Types.BINARY,Types.VARBINARY,Types.LONGVARBINARY,Types.BLOB -> bytes=rs.getBytes(i);
                            default -> {String val=rs.getString(i);bytes=val==null?null:val.getBytes(java.nio.charset.StandardCharsets.UTF_8);}
                        }
                        hash.update(java.nio.ByteBuffer.allocate(4).putInt(bytes==null?-1:bytes.length).array());
                        if(bytes!=null)hash.update(bytes);
                    }
                    entry.getValue().add(HexFormat.of().formatHex(hash.digest()));
                }
                Collections.sort(entry.getValue());
            }
        }
        return tables;
    }
    static void restore(Path source,Path backup,Path dir)throws Exception{
        Path temp=Files.createTempDirectory("h2-restore");
        Path input=Files.copy(backup,temp.resolve("input.mv.db"));
        var rollback=Class.forName("org.h2.mvstore.MVStoreTool").getDeclaredMethod("rollback",String.class,long.class,java.io.Writer.class);
        rollback.setAccessible(true);
        long version=(Long)rollback.invoke(null,input.toString(),139L,java.io.Writer.nullWriter());
        if(version!=139)throw new IllegalStateException("Unexpected H2 revision");
        Files.move(Path.of(input+".temp"),temp.resolve("candidate.mv.db"));
        Path script=temp.resolve("export.sql");
        Path out=Files.createTempDirectory(dir,"rebuilt-").resolve("validated");
        Map<String,List<String>> before;
        try{
            try(var c=open(temp.resolve("candidate"),";IFEXISTS=TRUE"); var st=c.createStatement()){
                before=snapshot(st);
                st.execute("SCRIPT TO '"+script+"'");
            }
            System.out.println("Rescue exported revision 139");
            try(var c=open(out,"");var st=c.createStatement()){
                st.execute("RUNSCRIPT FROM '"+script+"'");
                st.execute("CHECKPOINT SYNC");
            }
        }finally{Files.deleteIfExists(script);}
        try(var c=open(out,";IFEXISTS=TRUE;ACCESS_MODE_DATA=r");var st=c.createStatement()){
            if(!before.equals(snapshot(st))) throw new IllegalStateException("Restored data mismatch");
        }
        System.out.println("Rescue verified all 32 tables and all row hashes");
        Path rebuilt=Path.of(out+".mv.db");
        try(var ch=java.nio.channels.FileChannel.open(rebuilt,StandardOpenOption.WRITE)){ch.force(true);}
        if(Files.mismatch(source,backup)!=-1)throw new IllegalStateException("Source changed");
        Files.move(rebuilt,source,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        System.out.println("Rescue activated verified database; original preserved");
    }
}
