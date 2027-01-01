import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Offline recovery rehearsal. Only inspect copies, never start with unverified data. */
public class H2Inspection {
    public static void main(String[] args) throws Exception {
        String base = "/var/data/chewbecca-youtube";
        String url = System.getenv("SPRING_DATASOURCE_URL");
        if (url == null || !url.split(";")[0].equals("jdbc:h2:file:" + base)) return;
        Path source=Path.of(base+".mv.db");
        Path dir=Path.of("/var/data/h2-rescue-20270101");
        System.out.println("Rescue size="+Files.size(source)+" free="+Files.getFileStore(source).getUsableSpace());
        if (Files.size(source)!=245760 || Files.getFileStore(source).getUsableSpace()<4000000) throw new IllegalStateException();
        Files.createDirectories(dir);
        Path backup=dir.resolve("original.mv.db");
        if (!Files.exists(backup)) {
            Files.copy(source,backup);
            try(var ch=java.nio.channels.FileChannel.open(backup,StandardOpenOption.WRITE)){ ch.force(true); }
        }
        if(Files.mismatch(source,backup)!=-1) throw new IllegalStateException("File changed");
        System.out.println("Rescue original preserved "+java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(backup))));
        Path work=Files.createTempDirectory("h2test");
        Path test=work.resolve("test.mv.db");
        Files.copy(backup,test);
        if (!check(work.resolve("test"),";RECOVER=1")) {
            Class<?> tool=Class.forName("org.h2.mvstore.MVStoreTool");
            var rollback=tool.getDeclaredMethod("rollback",String.class,long.class,java.io.Writer.class);
            rollback.setAccessible(true);
            long version=Long.MAX_VALUE;
            for(int i=0;i<8;i++){
                Path copy=work.resolve("r"+i+".mv.db");
                Files.copy(backup,copy);
                long v=(Long)rollback.invoke(null,copy.toString(),version,java.io.Writer.nullWriter());
                System.out.println("Rescue candidate version="+v);
                if(v<0)break;
                Files.move(Path.of(copy+".temp"),work.resolve("candidate"+i+".mv.db"));
                if(check(work.resolve("candidate"+i),"")) break;
                version=v-1;
            }
        }
        throw new IllegalStateException("Offline inspection completed; original unchanged");
    }
    static boolean check(Path path,String flags) throws Exception {
        try(var db=DriverManager.getConnection("jdbc:h2:file:"+path+";IFEXISTS=TRUE"+flags,
                System.getenv("SPRING_DATASOURCE_USERNAME"),System.getenv("SPRING_DATASOURCE_PASSWORD"));
            var st=db.createStatement()){
            List<String> names=new ArrayList<>();
            try(var rs=st.executeQuery("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='PUBLIC' AND TABLE_TYPE='BASE TABLE'")){
                while(rs.next())names.add(rs.getString(1));
            }
            System.out.println("Rescue tables="+names.size());
            for(String name:names){
                long n=0;
                try(var rs=st.executeQuery("SELECT * FROM PUBLIC."+st.enquoteIdentifier(name,true))){
                    while(rs.next()) n++;
                }
                if(n>0 && name.matches("[a-zA-Z0-9_]+"))System.out.println("Rescue "+name+" rows="+n);
            }
            try(var rs=st.executeQuery("SCRIPT")){while(rs.next())rs.getString(1);}
            System.out.println("Rescue script readable "+path.getFileName());
            return true;
        }catch(SQLException e){System.out.println("Rescue failed "+path.getFileName()+" code="+e.getErrorCode());return false;}
    }
}
