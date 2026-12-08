package it.chewbecca.youtubeanalytics.growthhub;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;

import static org.springframework.http.HttpStatus.*;

@Component
@ConditionalOnProperty(name="app.growth-hub.enabled", havingValue="true")
public class GrowthHubStore {
    private final HikariDataSource pool;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public GrowthHubStore(@Value("${app.growth-hub.jdbc-url:}") String url,
                          @Value("${app.growth-hub.username:}") String username,
                          @Value("${app.growth-hub.password:}") String password,
                          ObjectMapper json, Clock clock) {
        if (!url.startsWith("jdbc:postgresql:") || username.isBlank() || password.isBlank())
            throw new IllegalStateException("Growth Hub richiede una connessione PostgreSQL dedicata");
        var cfg = new HikariConfig();
        cfg.setPoolName("GrowthHubPool");
        cfg.setJdbcUrl(url);
        cfg.setUsername(username);
        cfg.setPassword(password);
        cfg.setDriverClassName("org.postgresql.Driver");
        cfg.setMaximumPoolSize(2);
        cfg.setMinimumIdle(0);
        cfg.setIdleTimeout(30_000);
        cfg.setConnectionTimeout(8_000);
        cfg.setInitializationFailTimeout(-1);
        this.pool = new HikariDataSource(cfg);
        this.db = new JdbcTemplate(pool);
        this.db.setQueryTimeout(15);
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(pool));
        this.json = json;
        this.clock = clock;
    }

    @PreDestroy void close() { pool.close(); }
    private OffsetDateTime now() { return clock.instant().atOffset(ZoneOffset.UTC); }
    private static String uuid() { return UUID.randomUUID().toString(); }

    public record Member(String id,String name,String responsibility,boolean active) {}
    public record Schedule(int day,LocalTime reportTime,LocalTime executionTime,boolean enabled,int revision) {}
    public record Week(String id,LocalDate weekStart,OffsetDateTime scheduledAt,OffsetDateTime executeAt,String status,String channelId,OffsetDateTime expiresAt) {}
    public record Report(String id,String weekId,String memberId,String status,String title,String summary,JsonNode evidence) {}
    public record Task(String id,String weekId,String memberId,String kind,String targetId,String title,String reason,
                       String beforeText,String afterText,String sourceId,Integer sourceRevision,String sourceChoice,
                       String status,int revision,OffsetDateTime decidedAt,OffsetDateTime executionStartedAt,OffsetDateTime completedAt,String resultCode) {
        @JsonProperty("feedback")
        public GrowthHubTaskFeedback feedback() {
            return GrowthHubTaskFeedback.of(kind,status,decidedAt,resultCode);
        }
    }
    public record TaskInput(String kind,String targetId,String key,String title,String reason,String beforeText,
                            String afterText,String sourceId,Integer sourceRevision,String sourceChoice) {
        public static TaskInput manual(String target,String key,String title,String reason) {
            return new TaskInput("MANUAL",target,key,title,reason,null,null,null,null,null);
        }
    }

    private static Member member(java.sql.ResultSet r,int i) throws java.sql.SQLException {
        return new Member(r.getString("id"),r.getString("display_name"),r.getString("responsibility"),r.getBoolean("active"));
    }
    private static Week week(java.sql.ResultSet r,int i) throws java.sql.SQLException {
        return new Week(r.getString("id"),r.getObject("week_start",LocalDate.class),
                r.getObject("scheduled_at",OffsetDateTime.class),r.getObject("execute_at",OffsetDateTime.class),
                r.getString("status"),r.getString("channel_id"),r.getObject("expires_at",OffsetDateTime.class));
    }
    private static Task task(java.sql.ResultSet r,int i) throws java.sql.SQLException {
        return new Task(r.getString("id"),r.getString("week_id"),r.getString("member_id"),r.getString("kind"),
                r.getString("target_id"),r.getString("title"),r.getString("reason"),r.getString("before_text"),
                r.getString("after_text"),r.getString("source_id"),r.getObject("source_revision",Integer.class),
                r.getString("source_choice"),r.getString("status"),r.getInt("revision"),
                r.getObject("decided_at",OffsetDateTime.class),r.getObject("execution_started_at",OffsetDateTime.class),r.getObject("completed_at",OffsetDateTime.class),r.getString("result_code"));
    }
    private Report report(java.sql.ResultSet r,int i) throws java.sql.SQLException {
        try {
            return new Report(r.getString("id"),r.getString("week_id"),r.getString("member_id"),r.getString("status"),
                    r.getString("title"),r.getString("summary"),json.readTree(r.getString("evidence_json")));
        } catch (Exception e) { throw new java.sql.SQLException("Report non leggibile",e); }
    }
    private static <T> T one(List<T> rows,String message) {
        if (rows.size()!=1) throw new ResponseStatusException(NOT_FOUND,message);
        return rows.getFirst();
    }
    public List<Member> members() { return db.query("select * from gh_member order by id",GrowthHubStore::member); }
    public Member authenticate(String token) {
        if (token==null || !token.matches("[A-Za-z0-9_-]{43}")) throw new ResponseStatusException(UNAUTHORIZED,"Accesso richiesto");
        var rows=db.query("select * from gh_member where token_hash=? and active=true",GrowthHubStore::member,digest(token));
        if (rows.size()!=1) throw new ResponseStatusException(UNAUTHORIZED,"Accesso non valido");
        return rows.getFirst();
    }
    public Map<String,Object> rotateToken(String id) {
        byte[] bytes=new byte[32];random.nextBytes(bytes);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        if (db.update("update gh_member set token_hash=?,active=true where id=?",digest(token),id)!=1)
            throw new ResponseStatusException(NOT_FOUND,"Utente non trovato");
        return Map.of("memberId",id,"token",token,"note","Mostrato una sola volta; il token precedente non è più valido");
    }
    public void revokeToken(String id) {
        if (db.update("update gh_member set token_hash=null,active=false where id=?",id)!=1)
            throw new ResponseStatusException(NOT_FOUND,"Utente non trovato");
    }
    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    public Schedule schedule() {
        return one(db.query("select * from gh_schedule where id=1",(r,i)->new Schedule(r.getInt("report_day"),
                r.getObject("report_time",LocalTime.class),r.getObject("execution_time",LocalTime.class),
                r.getBoolean("enabled"),r.getInt("revision"))),"Configurazione assente");
    }
    public Schedule updateSchedule(Schedule s) {
        if(s.day()<1||s.day()>7||s.reportTime()==null||s.executionTime()==null
                ||s.reportTime().getSecond()!=0||s.reportTime().getNano()!=0||s.executionTime().getSecond()!=0||s.executionTime().getNano()!=0)
            throw new ResponseStatusException(BAD_REQUEST,"Giorno ISO 1–7 e orari HH:mm");
        if(db.update("update gh_schedule set report_day=?,report_time=?,execution_time=?,enabled=?,revision=revision+1,updated_at=? where id=1 and revision=?",
                s.day(),s.reportTime(),s.executionTime(),s.enabled(),now(),s.revision())!=1)
            throw new ResponseStatusException(CONFLICT,"Configurazione cambiata: ricarica");
        return schedule();
    }

    public Optional<Week> startWeek(LocalDate key,OffsetDateTime scheduled,OffsetDateTime execute,String channel) {
        String id=uuid();
        int n=db.update("""
                insert into gh_week(id,week_start,scheduled_at,execute_at,status,channel_id,expires_at)
                values(?,?,?,?,'GENERATING',?,?) on conflict(week_start) do nothing
                """,id,key,scheduled,execute,channel,scheduled.plusDays(28));
        return n==1?Optional.of(week(id)):Optional.empty();
    }
    public Week week(String id) {
        return one(db.query("select * from gh_week where id=? and expires_at>?",GrowthHubStore::week,id,now()),"Settimana non disponibile");
    }
    public List<Week> weeks() {
        return db.query("select * from gh_week where expires_at>? order by week_start desc limit 4",GrowthHubStore::week,now());
    }
    public void finishWeek(String id,String status) {
        db.update("update gh_week set status=?,finished_at=? where id=? and status='GENERATING'",status,now(),id);
    }
    public void saveReport(Week week,String member,String status,String title,String summary,Object evidence,List<TaskInput> tasks) {
        String serialized;
        try { serialized=json.writeValueAsString(evidence); } catch(Exception e) { throw new IllegalArgumentException("Report non serializzabile",e); }
        if(serialized.getBytes(StandardCharsets.UTF_8).length>65536) throw new IllegalArgumentException("Report oltre 64 KiB");
        tx.executeWithoutResult(t->{
            db.update("insert into gh_report(id,week_id,member_id,status,title,summary,evidence_json) values(?,?,?,?,?,?,?) on conflict(week_id,member_id) do nothing",
                    uuid(),week.id(),member,status,title,summary,serialized);
            for(var item:tasks.stream().limit(10).toList()) insertTask(week,member,item);
        });
    }

    public List<Report> reports(String memberId) {
        return db.query("select r.* from gh_report r join gh_week w on w.id=r.week_id where r.member_id=? and w.expires_at>? order by w.week_start desc limit 4",
                this::report,memberId,now());
    }
    public List<Task> tasks(String memberId,String weekId) {
        return db.query("select t.* from gh_task t join gh_week w on w.id=t.week_id where t.member_id=? and t.week_id=? and w.expires_at>? order by t.created_at,t.id limit 50",
                GrowthHubStore::task,memberId,weekId,now());
    }

    private Task insertTask(Week week,String member,TaskInput input) {
        String id=uuid();
        int n=db.update("""
                insert into gh_task(id,week_id,member_id,kind,target_id,dedupe_key,title,reason,before_text,after_text,
                source_id,source_revision,source_choice,status) values(?,?,?,?,?,?,?,?,?,?,?,?,?,'PENDING')
                on conflict(week_id,dedupe_key) do nothing
                """,id,week.id(),member,input.kind(),input.targetId(),input.key(),input.title(),input.reason(),input.beforeText(),
                input.afterText(),input.sourceId(),input.sourceRevision(),input.sourceChoice());
        if(n==1) return findTask(id);
        return one(db.query("select * from gh_task where week_id=? and dedupe_key=?",GrowthHubStore::task,week.id(),input.key()),"Attività non trovata");
    }

    public Task stage(Week week,String member,TaskInput input) {
        return tx.execute(s->{
            var locked=one(db.query("select * from gh_week where id=? for update",GrowthHubStore::week,week.id()),"Settimana non trovata");
            if(!List.of("READY","PARTIAL").contains(locked.status())||!now().isBefore(locked.executeAt()))
                throw new ResponseStatusException(CONFLICT,"Finestra proposte chiusa");
            Integer count=db.queryForObject("select count(*) from gh_task where week_id=? and kind<>'MANUAL'",Integer.class,week.id());
            if(count!=null&&count>=20) throw new ResponseStatusException(CONFLICT,"Massimo 20 modifiche automatiche per settimana");
            return insertTask(locked,member,input);
        });
    }
    private Task findTask(String id) {
        return one(db.query("select * from gh_task where id=?",GrowthHubStore::task,id),"Attività non trovata");
    }
    private void audit(Task t,String actor,String event) {
        db.update("insert into gh_audit(id,week_id,task_id,member_id,revision,event) values(?,?,?,?,?,?)",
                uuid(),t.weekId(),t.id(),actor,t.revision(),event);
    }

    public Task decide(Member member,String id,int revision,String decision) {
        if(!Set.of("APPROVED","REJECTED","DONE").contains(decision))
            throw new ResponseStatusException(BAD_REQUEST,"Decisione non valida");
        return tx.execute(s->{
            var task=one(db.query("select * from gh_task where id=? and member_id=? for update",GrowthHubStore::task,id,member.id()),"Attività non trovata");
            var week=week(task.weekId());
            if(task.revision()!=revision) throw new ResponseStatusException(CONFLICT,"Revisione non aggiornata");
            if(!List.of("READY","PARTIAL").contains(week.status()))
                throw new ResponseStatusException(CONFLICT,"Report non disponibile");
            boolean manual="MANUAL".equals(task.kind());
            if(!manual&&!now().isBefore(week.executeAt())) throw new ResponseStatusException(CONFLICT,"Finestra approvazioni chiusa");
            if("DONE".equals(decision)) {
                if(!manual||!"APPROVED".equals(task.status())) throw new ResponseStatusException(CONFLICT,"Solo attività manuale approvata");
            } else if(!List.of("PENDING","APPROVED","REJECTED").contains(task.status()))
                throw new ResponseStatusException(CONFLICT,"Attività non modificabile");
            db.update("update gh_task set status=?,revision=revision+1,decided_at=?,decided_by=?,completed_at=? where id=? and revision=?",
                    decision,"DONE".equals(decision)?task.decidedAt():now(),member.id(),"DONE".equals(decision)?now():null,id,revision);
            var result=findTask(id);audit(result,member.id(),decision);return result;
        });
    }

    public Optional<Task> claimNext() {
        return tx.execute(s->{
            var rows=db.query("""
                    select t.* from gh_task t join gh_week w on w.id=t.week_id join gh_member m on m.id=t.member_id
                    where t.status='APPROVED' and t.kind<>'MANUAL' and m.active=true
                    and t.decided_by=t.member_id and t.decided_at<w.execute_at and w.execute_at<=?
                    and w.execute_at>? and w.expires_at>? and w.status in ('READY','PARTIAL')
                    order by t.created_at,t.id limit 1 for update of t skip locked
                    """,GrowthHubStore::task,now(),now().minusHours(24),now());
            if(rows.isEmpty())return Optional.empty();
            var t=rows.getFirst();
            int n=db.update("update gh_task set status='EXECUTING',execution_started_at=?,revision=revision+1 where id=? and status='APPROVED' and revision=?",
                    now(),t.id(),t.revision());
            if(n!=1)return Optional.empty();
            var claimed=findTask(t.id());audit(claimed,t.memberId(),"EXECUTING");return Optional.of(claimed);
        });
    }
    public void finishTask(Task t,String state,String code) {
        if(!Set.of("APPLIED","DRY_RUN","STALE","FAILED","UNKNOWN").contains(state))throw new IllegalArgumentException("Stato finale non valido");
        tx.executeWithoutResult(s->{
            int n=db.update("update gh_task set status=?,result_code=?,completed_at=?,revision=revision+1 where id=? and status='EXECUTING' and revision=?",
                    state,code,now(),t.id(),t.revision());
            if(n==1)audit(findTask(t.id()),t.memberId(),state);
        });
    }

    // Only the isolated Hub database is affected. Uncertain writes are never automatically replayed.
    public void recoverExecution() {
        var time=now();
        tx.executeWithoutResult(t->{
            var interrupted=db.query("""
                    update gh_task set status='UNKNOWN',result_code='INTERRUPTED',completed_at=?,revision=revision+1
                    where status='EXECUTING' and execution_started_at<? returning *
                    """,GrowthHubStore::task,time,time.minusHours(2));
            interrupted.forEach(task->audit(task,task.memberId(),"UNKNOWN"));
            var expired=db.query("""
                    update gh_task set status='EXPIRED',result_code='WINDOW_EXPIRED',completed_at=?,revision=revision+1
                    where kind<>'MANUAL' and ((status='PENDING' and week_id in(select id from gh_week where execute_at<=?))
                    or (status='APPROVED' and week_id in(select id from gh_week where execute_at<=?))) returning *
                    """,GrowthHubStore::task,time,time,time.minusHours(24));
            expired.forEach(task->audit(task,task.memberId(),"EXPIRED"));
        });
    }

    public void maintenance() {
        recoverExecution();
        db.update("update gh_week set status='FAILED',finished_at=? where status='GENERATING' and created_at<?",now(),now().minusHours(2));
        db.update("delete from gh_week where expires_at<=?",now());
    }
}
