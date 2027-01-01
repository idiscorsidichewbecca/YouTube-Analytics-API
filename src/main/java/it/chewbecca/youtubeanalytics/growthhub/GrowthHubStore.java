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
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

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
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(12);
    private final AtomicBoolean queueChanged=new AtomicBoolean(true);
    private static final int MAX_PROPOSALS=15;
    static final int COMMUNITY_TARGET=30;
    static int proposalLimit(String member) { return "matteo-galli".equals(member)?COMMUNITY_TARGET+MAX_PROPOSALS:Set.of("simone","nicola").contains(member)?MAX_PROPOSALS:0; }
    static String proposalLane(String member,String key) {
        if("matteo-galli".equals(member)) {
            if(key.startsWith("comment:"))return "YOUTUBE_COMMUNITY";
            if(key.startsWith("ig-comment:"))return "INSTAGRAM_COMMUNITY";
        }
        return "EDITORIAL";
    }
    static int laneLimit(String member) { return proposalLimit(member)>0?MAX_PROPOSALS:0; }
    static boolean communityLane(String lane) {
        return "YOUTUBE_COMMUNITY".equals(lane)||"INSTAGRAM_COMMUNITY".equals(lane);
    }
    static int communityRemaining(int usedYoutube,int usedInstagram,int activeYoutube,int activeInstagram) {
        return Math.max(0,COMMUNITY_TARGET-Math.max(usedYoutube+usedInstagram,activeYoutube+activeInstagram));
    }
    private static String taskLaneSql() {
        return "case when t.member_id='matteo-galli' and t.kind='COMMENT_REPLY' then 'YOUTUBE_COMMUNITY' "+
               "when t.member_id='matteo-galli' and t.kind in ('IG_COMMENT_REPLY','IG_COMMENT_HIDE') then 'INSTAGRAM_COMMUNITY' else 'EDITORIAL' end";
    }
    public record LaneCapacity(int used,int active,int limit) {}
    public Map<String,LaneCapacity> proposalCapacity(String weekId,String member) {
        if(laneLimit(member)==0)return Map.of();
        var result=new LinkedHashMap<String,LaneCapacity>();
        result.put("EDITORIAL",new LaneCapacity(weeklyCount(weekId,member,"EDITORIAL"),activeCount(member,"EDITORIAL"),laneLimit(member)));
        if("matteo-galli".equals(member)){
            int ytUsed=weeklyCount(weekId,member,"YOUTUBE_COMMUNITY"),igUsed=weeklyCount(weekId,member,"INSTAGRAM_COMMUNITY");
            int ytActive=activeCount(member,"YOUTUBE_COMMUNITY"),igActive=activeCount(member,"INSTAGRAM_COMMUNITY");
            // Shared capacity: each lane may use the remaining slots, but never both.
            int remaining=communityRemaining(ytUsed,igUsed,ytActive,igActive);
            result.put("YOUTUBE_COMMUNITY",new LaneCapacity(ytUsed,ytActive,ytUsed+remaining));
            result.put("INSTAGRAM_COMMUNITY",new LaneCapacity(igUsed,igActive,igUsed+remaining));
        }
        return result;
    }
    private int weeklyCount(String weekId,String member,String lane) {
        Integer n=db.queryForObject("select count(*) from gh_proposal_registry where week_id=? and member_id=? and lane in (?, 'LEGACY')",
                Integer.class,weekId,member,lane);
        return n==null?0:n;
    }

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
    public record Schedule(int day,LocalTime reportTime,LocalTime executionTime,boolean enabled,int revision,
                           Integer executionDay,Integer editorialExpiryDay,LocalTime editorialExpiryTime,
                           @com.fasterxml.jackson.annotation.JsonIgnore Integer thumbnailDay,@com.fasterxml.jackson.annotation.JsonIgnore LocalTime thumbnailTime,
                           @com.fasterxml.jackson.annotation.JsonIgnore Integer thumbnailExpiryDay,@com.fasterxml.jackson.annotation.JsonIgnore LocalTime thumbnailExpiryTime) {
        public Schedule(int day,LocalTime reportTime,LocalTime executionTime,boolean enabled,int revision) {
            this(day,reportTime,executionTime,enabled,revision,7,1,LocalTime.of(9,0),1,LocalTime.NOON,2,LocalTime.of(9,0));
        }
        public Schedule {
            if(executionDay==null)executionDay=7;
            if(editorialExpiryDay==null)editorialExpiryDay=1;
            if(editorialExpiryTime==null)editorialExpiryTime=LocalTime.of(9,0);
            if(thumbnailDay==null)thumbnailDay=1;
            if(thumbnailTime==null)thumbnailTime=LocalTime.NOON;
            if(thumbnailExpiryDay==null)thumbnailExpiryDay=2;
            if(thumbnailExpiryTime==null)thumbnailExpiryTime=LocalTime.of(9,0);
        }
    }
    public record Week(String id,LocalDate weekStart,OffsetDateTime scheduledAt,OffsetDateTime executeAt,String status,String channelId,OffsetDateTime expiresAt,
                       OffsetDateTime editorialExpiryAt,@com.fasterxml.jackson.annotation.JsonIgnore OffsetDateTime thumbnailExecuteAt,@com.fasterxml.jackson.annotation.JsonIgnore OffsetDateTime thumbnailExpiryAt) {
        public Week(String id,LocalDate weekStart,OffsetDateTime scheduledAt,OffsetDateTime executeAt,String status,String channelId,OffsetDateTime expiresAt) {
            this(id,weekStart,scheduledAt,executeAt,status,channelId,expiresAt,null,null,null);
        }
    }
    public record Report(String id,String weekId,String memberId,String status,String title,String summary,JsonNode evidence) {}
    public record Task(String id,String weekId,String memberId,String kind,String targetId,String title,String reason,
                       String beforeText,String afterText,String sourceId,Integer sourceRevision,String sourceChoice,
                       String status,int revision,OffsetDateTime decidedAt,OffsetDateTime executionStartedAt,OffsetDateTime completedAt,String resultCode,
                       OffsetDateTime createdAt,OffsetDateTime expiresAt,OffsetDateTime executionDueAt,OffsetDateTime executionRetryAt) {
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
                r.getString("status"),r.getString("channel_id"),r.getObject("expires_at",OffsetDateTime.class),
                r.getObject("editorial_expiry_at",OffsetDateTime.class),r.getObject("thumbnail_execute_at",OffsetDateTime.class),r.getObject("thumbnail_expiry_at",OffsetDateTime.class));
    }
    private static Task task(java.sql.ResultSet r,int i) throws java.sql.SQLException {
        return new Task(r.getString("id"),r.getString("week_id"),r.getString("member_id"),r.getString("kind"),
                r.getString("target_id"),r.getString("title"),r.getString("reason"),r.getString("before_text"),
                r.getString("after_text"),r.getString("source_id"),r.getObject("source_revision",Integer.class),
                r.getString("source_choice"),r.getString("status"),r.getInt("revision"),
                r.getObject("decided_at",OffsetDateTime.class),r.getObject("execution_started_at",OffsetDateTime.class),r.getObject("completed_at",OffsetDateTime.class),r.getString("result_code"),
                r.getObject("created_at",OffsetDateTime.class),r.getObject("expires_at",OffsetDateTime.class),
                r.getObject("execution_due_at",OffsetDateTime.class),r.getObject("execution_retry_at",OffsetDateTime.class));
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
    public Member member(String id) { return one(db.query("select * from gh_member where id=?",GrowthHubStore::member,id),"Utente non trovato"); }
    private void lockMember(String id) { one(db.query("select * from gh_member where id=? for update",GrowthHubStore::member,id),"Utente non trovato"); }
    public Member authenticate(String token) {
        if (token==null || !token.matches("[A-Za-z0-9_-]{43}")) throw new ResponseStatusException(UNAUTHORIZED,"Accesso richiesto");
        var rows=db.query("select * from gh_member where token_hash=? and active=true",GrowthHubStore::member,digest(token));
        if (rows.size()!=1) throw new ResponseStatusException(UNAUTHORIZED,"Accesso non valido");
        return rows.getFirst();
    }
    public record LoginSession(String token,String role,String username,boolean mustChangePassword,OffsetDateTime expiresAt) {}
    public record LoginProfile(String username,String memberId,boolean configured,boolean mustChangePassword) {}
    private record Account(String username,String memberId,String passwordHash,boolean mustChange,
                           boolean active,int failedAttempts,OffsetDateTime lockedUntil) {}

    private static Account account(java.sql.ResultSet r,int i) throws java.sql.SQLException {
        return new Account(r.getString("username"),r.getString("member_id"),r.getString("password_hash"),
                r.getBoolean("must_change"),r.getBoolean("active"),r.getInt("failed_attempts"),
                r.getObject("locked_until",OffsetDateTime.class));
    }
    private static boolean validPassword(String password,int min) {
        return password!=null&&password.length()>=min&&password.length()<=72
                &&password.getBytes(StandardCharsets.UTF_8).length<=72;
    }
    private static ResponseStatusException invalidLogin() {
        return new ResponseStatusException(UNAUTHORIZED,"Credenziali non valide o accesso temporaneamente bloccato");
    }
    private String sessionToken() {
        byte[] bytes=new byte[32];random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private LoginSession issueSession(Account a,boolean changeRequired) {
        String token=sessionToken();
        OffsetDateTime expires=changeRequired?now().plusMinutes(10):now().plusHours(8);
        db.update("update gh_login set session_hash=?,session_expires_at=?,failed_attempts=0,locked_until=null where username=?",
                digest(token),expires,a.username());
        return new LoginSession(token,a.memberId()==null?"admin":"member",a.username(),changeRequired,expires);
    }
    /** Serialize the small team login workload, limiting concurrent BCrypt CPU cost. */
    public synchronized LoginSession login(String username,String password) {
        if(username==null||username.length()>64||!validPassword(password,1))throw invalidLogin();
        String key=username.strip().toLowerCase(Locale.ROOT);
        if(!key.matches("[a-z0-9._-]{1,64}"))throw invalidLogin();
        var result=tx.execute(t->{
            var rows=db.query("""
                    select l.*,coalesce(m.active,true) as active from gh_login l
                    left join gh_member m on m.id=l.member_id where l.username=? for update of l
                    """,GrowthHubStore::account,key);
            if(rows.isEmpty())return null;
            var a=rows.getFirst();var time=now();
            if(!a.active()||a.passwordHash()==null||(a.lockedUntil()!=null&&a.lockedUntil().isAfter(time)))return null;
            if(!passwords.matches(password,a.passwordHash())) {
                int failures=a.lockedUntil()!=null?1:a.failedAttempts()+1;
                db.update("update gh_login set failed_attempts=?,locked_until=? where username=?",
                        failures,failures>=5?time.plusMinutes(15):null,key);
                return null;
            }
            return issueSession(a,a.mustChange());
        });
        if(result==null)throw invalidLogin();
        return result;
    }
    private Account sessionAccount(String token,boolean allowInitial,boolean lock) {
        if(token==null||!token.matches("[A-Za-z0-9_-]{43}"))throw invalidLogin();
        var sql="""
                select l.*,coalesce(m.active,true) as active from gh_login l
                left join gh_member m on m.id=l.member_id where l.session_hash=? and l.session_expires_at>?
                """;
        var rows=db.query(sql+(lock?" for update of l":""),GrowthHubStore::account,digest(token),now());
        if(rows.size()!=1)throw invalidLogin();
        var a=rows.getFirst();
        if(!a.active()||a.passwordHash()==null)throw invalidLogin();
        if(a.mustChange()&&!allowInitial)throw new ResponseStatusException(FORBIDDEN,"Cambia la password iniziale");
        return a;
    }
    public Member sessionMember(String token) {
        var a=sessionAccount(token,false,false);
        if(a.memberId()==null)throw new ResponseStatusException(FORBIDDEN,"Accesso riservato al responsabile");
        return member(a.memberId());
    }
    public void requireHubAdmin(String token) {
        if(sessionAccount(token,false,false).memberId()!=null)throw new ResponseStatusException(FORBIDDEN,"Solo admin");
    }
    public synchronized LoginSession changeInitialPassword(String token,String password) {
        if(!validPassword(password,14))
            throw new ResponseStatusException(BAD_REQUEST,"Scegli una nuova password di almeno 14 caratteri e massimo 72 byte");
        return tx.execute(t->{
            var a=sessionAccount(token,true,true);
            if(!a.mustChange()||passwords.matches(password,a.passwordHash()))
                throw new ResponseStatusException(BAD_REQUEST,"Password nuova richiesta");
            db.update("update gh_login set password_hash=?,must_change=false where username=?",passwords.encode(password),a.username());
            return issueSession(a,false);
        });
    }
    public record FirstAccessInvite(String username,String code,OffsetDateTime expiresAt) {}

    /** Only the existing administrator or an authenticated Hub administrator may issue an invitation.
        The initial Hub administrator can only be invited by the existing administrator. */
    public FirstAccessInvite issueInvite(String username,boolean allowAdmin) {
        if(username==null||!username.matches("[a-z0-9._-]{1,64}"))
            throw new ResponseStatusException(BAD_REQUEST,"Username non valido");
        if("admin".equals(username)&&!allowAdmin)
            throw new ResponseStatusException(FORBIDDEN,"Configurazione amministrativa riservata");
        String code=sessionToken();
        OffsetDateTime expires=now().plusDays(7);
        int n=db.update("""
                update gh_login set invite_hash=?,invite_expires_at=?
                where username=? and password_hash is null
                """,digest(code),expires,username);
        if(n!=1)throw new ResponseStatusException(CONFLICT,"Account già configurato o non disponibile");
        return new FirstAccessInvite(username,code,expires);
    }

    /** The invitation is bound to the identity, has high entropy, expires, and is consumed atomically. */
    public synchronized LoginSession firstAccess(String username,String code,String password) {
        if(username==null||username.length()>64||code==null||!code.matches("[A-Za-z0-9_-]{43}"))
            throw invalidLogin();
        if(!validPassword(password,14))
            throw new ResponseStatusException(BAD_REQUEST,"Scegli una password di almeno 14 caratteri e massimo 72 byte");
        String key=username.strip().toLowerCase(Locale.ROOT);
        if(!key.matches("[a-z0-9._-]{1,64}"))throw invalidLogin();
        return tx.execute(t->{
            var rows=db.query("""
                    select l.*,coalesce(m.active,true) as active from gh_login l
                    left join gh_member m on m.id=l.member_id
                    where l.username=? and l.password_hash is null and l.invite_hash=?
                    and l.invite_expires_at>? for update of l
                    """,GrowthHubStore::account,key,digest(code),now());
            if(rows.size()!=1)throw invalidLogin();
            var a=rows.getFirst();
            int n=db.update("""
                    update gh_login set password_hash=?,must_change=false,invite_hash=null,invite_expires_at=null
                    where username=? and password_hash is null
                    """,passwords.encode(password),key);
            if(n!=1)throw invalidLogin();
            if(a.memberId()!=null)db.update("update gh_member set active=true,token_hash=null where id=?",a.memberId());
            return issueSession(a,false);
        });
    }

    public void logoutSession(String token) {
        if(token!=null&&token.matches("[A-Za-z0-9_-]{43}"))
            db.update("update gh_login set session_hash=null,session_expires_at=null where session_hash=?",digest(token));
    }
    public List<LoginProfile> loginProfiles() {
        return db.query("select username,member_id,password_hash is not null as configured,must_change from gh_login order by username",
                (r,i)->new LoginProfile(r.getString("username"),r.getString("member_id"),r.getBoolean("configured"),r.getBoolean("must_change")));
    }
    /** Called only by authenticated provisioning controllers; initial passwords are never returned or logged. */
    public synchronized void provisionLogin(String username,String password,boolean allowAdmin) {
        if(username==null||!username.matches("[a-z0-9._-]{1,64}")||!validPassword(password,12))
            throw new ResponseStatusException(BAD_REQUEST,"Username o password iniziale non validi");
        if("admin".equals(username)&&!allowAdmin)throw new ResponseStatusException(FORBIDDEN,"Usa la configurazione amministrativa iniziale");
        tx.executeWithoutResult(t->{
            var rows=db.query("select username,member_id,password_hash is not null as configured,must_change from gh_login where username=? for update",
                    (r,i)->new LoginProfile(r.getString("username"),r.getString("member_id"),r.getBoolean("configured"),r.getBoolean("must_change")),username);
            var account=one(rows,"Profilo non trovato");
            db.update("update gh_login set password_hash=?,must_change=true,session_hash=null,session_expires_at=null,failed_attempts=0,locked_until=null,invite_hash=null,invite_expires_at=null where username=?",
                    passwords.encode(password),username);
            if(account.memberId()!=null)db.update("update gh_member set active=true,token_hash=null where id=?",account.memberId());
        });
    }
    public void disableLogin(String username) {
        if("admin".equals(username))throw new ResponseStatusException(FORBIDDEN,"L’admin non può essere disattivato qui");
        tx.executeWithoutResult(t->{
            var rows=db.query("select member_id from gh_login where username=? for update",(r,i)->r.getString(1),username);
            String memberId=one(rows,"Profilo non trovato");
            db.update("update gh_login set password_hash=null,must_change=true,session_hash=null,session_expires_at=null,failed_attempts=0,locked_until=null,invite_hash=null,invite_expires_at=null where username=?",username);
            db.update("update gh_member set active=false,token_hash=null where id=?",memberId);
            db.update("delete from gh_push_device where member_id=?",memberId);
        });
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
    JdbcTemplate hubDatabase() { return db; }
    static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    public Schedule schedule() {
        return one(db.query("select * from gh_schedule where id=1",(r,i)->new Schedule(r.getInt("report_day"),
                r.getObject("report_time",LocalTime.class),r.getObject("execution_time",LocalTime.class),
                r.getBoolean("enabled"),r.getInt("revision"),r.getInt("execution_day"),r.getInt("editorial_expiry_day"),
                r.getObject("editorial_expiry_time",LocalTime.class),r.getInt("thumbnail_day"),r.getObject("thumbnail_time",LocalTime.class),
                r.getInt("thumbnail_expiry_day"),r.getObject("thumbnail_expiry_time",LocalTime.class))),"Configurazione assente");
    }
    private final java.util.concurrent.atomic.AtomicLong calendarRevision = new java.util.concurrent.atomic.AtomicLong();
    long calendarRevision() { return calendarRevision.get(); }
    boolean hasQueueChange() { return queueChanged.get(); }
    OffsetDateTime nextExpiry() {
        return db.queryForObject("select min(expires_at) from gh_task where status='PENDING'", OffsetDateTime.class);
    }
    public Schedule updateSchedule(Schedule s) {
        if(s.day()<1||s.day()>7||s.reportTime()==null||s.executionTime()==null
                ||s.reportTime().getSecond()!=0||s.reportTime().getNano()!=0||s.executionTime().getSecond()!=0||s.executionTime().getNano()!=0)
            throw new ResponseStatusException(BAD_REQUEST,"Giorno ISO 1–7 e orari HH:mm");
        if(!GrowthHubCoordinator.validSchedule(s))
            throw new ResponseStatusException(BAD_REQUEST,"Il report deve precedere il batch. Scegli un giorno diverso per la scadenza e usa orari HH:mm.");
        if(db.update("update gh_schedule set report_day=?,report_time=?,execution_time=?,enabled=?,execution_day=?,editorial_expiry_day=?,editorial_expiry_time=?,revision=revision+1,updated_at=? where id=1 and revision=?",
                s.day(),s.reportTime(),s.executionTime(),s.enabled(),s.executionDay(),s.editorialExpiryDay(),s.editorialExpiryTime(),now(),s.revision())!=1)
            throw new ResponseStatusException(CONFLICT,"Configurazione cambiata: ricarica");
        calendarRevision.incrementAndGet();
        return schedule();
    }

    public record AutomationHealth(String job, int consecutiveFailures, String lastOutcome, String lastCode,
                                   OffsetDateTime lastRunAt, OffsetDateTime blockedAt) {}

    public List<AutomationHealth> automationHealth() {
        return db.query("""
                select * from gh_automation_health order by job
                """, (r, i) -> new AutomationHealth(r.getString("job"), r.getInt("consecutive_failures"),
                r.getString("last_outcome"), r.getString("last_code"), r.getObject("last_run_at", OffsetDateTime.class),
                r.getObject("blocked_at", OffsetDateTime.class)));
    }

    boolean schedulingAllowed() {
        return Boolean.TRUE.equals(db.queryForObject("""
                select enabled and not exists(select 1 from gh_automation_health where blocked_at is not null)
                from gh_schedule where id=1
                """, Boolean.class));
    }

    public void resumeAutomation() {
        calendarRevision.incrementAndGet();
        db.update("update gh_automation_health set consecutive_failures=0, blocked_at=null");
    }

    Optional<Week> openDiscoveryWeek(LocalDate key) {
        return db.query("""
                select * from gh_week where week_start=? and status in ('READY','PARTIAL') and execute_at>?
                """, GrowthHubStore::week, key, now()).stream().findFirst();
    }

    Set<String> occupiedVideoSources() {
        return new HashSet<>(db.queryForList("""
                select distinct target_id from gh_task
                where kind in ('VIDEO_TITLE','VIDEO_DESCRIPTION','VIDEO_THUMBNAIL')
                  and (status in ('APPROVED','EXECUTING','UNKNOWN') or (status='PENDING' and expires_at>?))
                """, String.class, now()));
    }

    Optional<OffsetDateTime> claimDiscovery() {
        var time = now();
        var rows = db.query("""
                update gh_automation_health set claimed_at=?
                where job='DISCOVERY' and claimed_at is null and (next_attempt_at is null or next_attempt_at<=?)
                    and exists(select 1 from gh_schedule where id=1 and enabled)
                    and not exists(select 1 from gh_automation_health where blocked_at is not null)
                returning claimed_at
                """, (rs, i) -> rs.getObject(1, OffsetDateTime.class), time, time);
        return rows.stream().findFirst();
    }

    void finishDiscovery(OffsetDateTime slot, String outcome, String code, OffsetDateTime nextAttempt) {
        tx.executeWithoutResult(t -> {
            int updated = db.update("""
                    update gh_automation_health set claimed_at=null,next_attempt_at=?
                    where job='DISCOVERY' and claimed_at=?
                    """, nextAttempt, slot);
            if (updated == 1) recordAutomationRun("DISCOVERY", slot, outcome, code);
        });
    }

    void recoverDiscovery() {
        var now = now();
        var abandoned = db.query("""
                select claimed_at from gh_automation_health where job='DISCOVERY' and claimed_at<?
                """, (rs, i) -> rs.getObject(1, OffsetDateTime.class), now.minusMinutes(30));
        for (var slot : abandoned) finishDiscovery(slot, "FAILED", "INTERRUPTED", now.plusDays(2));
    }

    boolean reserveApiBudget(LocalDate day, String bucket, int units, int limit) {
        return db.update("""
                insert into gh_api_usage(quota_day,bucket,used)
                select ?,?,? where cast(? as integer)<=?
                on conflict(quota_day,bucket) do update set used=gh_api_usage.used+excluded.used
                where gh_api_usage.used+excluded.used<=?
                """, day, bucket, units, units, limit, limit) == 1;
    }

    Map<String, Integer> apiUsage(LocalDate day) {
        return db.query("select bucket,used from gh_api_usage where quota_day=?", rs -> {
            var usage = new HashMap<String, Integer>();
            while (rs.next()) usage.put(rs.getString(1), rs.getInt(2));
            return usage;
        }, day);
    }

    void recordAutomationRun(String job, OffsetDateTime slot, String outcome, String code) {
        var time = now();
        db.update("""
                update gh_automation_health set
                    consecutive_failures=case when ?='FAILED' then least(3,consecutive_failures+1)
                                              when ?='SUCCEEDED' then 0 else consecutive_failures end,
                    blocked_at=case when ?='FAILED' and consecutive_failures>=2 then cast(? as timestamptz) else null end,
                    last_slot=?, last_outcome=?, last_code=?, last_run_at=?
                where job=? and blocked_at is null and (last_slot is null or last_slot<?)
                """, outcome, outcome, outcome, time, slot, outcome, code, time, job, slot);
    }

    void recordDeferredReport(String weekId, OffsetDateTime slot, OffsetDateTime retryAt) {
        tx.executeWithoutResult(t -> {
            int updated = db.update("""
                    update gh_week set report_started_at=null,report_retry_at=? where id=? and status='GENERATING'
                    """, retryAt, weekId);
            if (updated == 1) {
                db.update("""
                        update gh_automation_health set last_outcome='DEFERRED',last_code='API_BUDGET',last_run_at=?
                        where job='REPORT' and blocked_at is null and (last_slot is null or last_slot<?)
                        """, now(), slot);
            }
        });
    }

    Optional<OffsetDateTime> reportRetryAt(LocalDate key) {
        return db.query("""
                select report_retry_at from gh_week where week_start=? and report_retry_at is not null
                """, (r, i) -> r.getObject(1, OffsetDateTime.class), key).stream().findFirst();
    }

    public Optional<Week> startWeek(LocalDate key, OffsetDateTime scheduled, OffsetDateTime execute, String channel) {
        var config=schedule();
        var rows = db.query("""
                insert into gh_week(id,week_start,scheduled_at,execute_at,status,channel_id,expires_at,report_started_at,editorial_expiry_at)
                select ?,?,?,?,'GENERATING',?,?,?,?
                where exists(select 1 from gh_schedule where id=1 and enabled)
                    and not exists(select 1 from gh_automation_health where blocked_at is not null)
                on conflict(week_start) do update set report_started_at=excluded.report_started_at,report_retry_at=null
                where gh_week.status='GENERATING' and gh_week.report_retry_at<=excluded.report_started_at
                    and gh_week.channel_id=excluded.channel_id and gh_week.execute_at>excluded.report_started_at
                returning *
                """, GrowthHubStore::week, uuid(), key, scheduled, execute, channel, scheduled.plusDays(28), now(),
                GrowthHubCoordinator.followingSlot(execute,config.editorialExpiryDay(),config.editorialExpiryTime()));
        return rows.stream().findFirst();
    }
    /** Fill missing calendar fields only; never move an existing deadline or task. */
    void repairOpenWeekCalendar(LocalDate key) {
        var config=schedule();
        var time=now();
        tx.executeWithoutResult(t -> {
            var weeks=db.query("""
                    select * from gh_week where week_start=? and status in ('READY','PARTIAL')
                    and execute_at>? and expires_at>? and
                    editorial_expiry_at is null
                    for update
                    """,GrowthHubStore::week,key,time,time);
            for(var w:weeks) {
                db.update("update gh_week set editorial_expiry_at=? where id=?",
                        GrowthHubCoordinator.followingSlot(w.executeAt(),config.editorialExpiryDay(),config.editorialExpiryTime()),w.id());
            }
        });
    }

    public Week week(String id) {
        return one(db.query("select * from gh_week where id=? and expires_at>?",GrowthHubStore::week,id,now()),"Settimana non disponibile");
    }
    public List<Week> weeks() {
        return db.query("select * from gh_week where expires_at>? order by week_start desc limit 4",GrowthHubStore::week,now());
    }
    public void finishWeek(Week week, String status, String code) {
        tx.executeWithoutResult(t -> {
            if (db.update("""
                    update gh_week set status=?,finished_at=?,report_retry_at=null where id=? and status='GENERATING'
                    """, status, now(), week.id()) == 1) {
                recordAutomationRun("REPORT", week.scheduledAt(), "FAILED".equals(status) ? "FAILED" : "SUCCEEDED", code);
            }
        });
    }

    Map<String, String> reportStatuses(String weekId) {
        return db.query("select member_id,status from gh_report where week_id=?", rs -> {
            var statuses = new HashMap<String, String>();
            while (rs.next()) statuses.put(rs.getString(1), rs.getString(2));
            return statuses;
        }, weekId);
    }

    public void saveReport(Week week,String member,String status,String title,String summary,Object evidence,List<TaskInput> tasks) {
        String serialized;
        try { serialized=json.writeValueAsString(evidence); } catch(Exception e) { throw new IllegalArgumentException("Report non serializzabile",e); }
        if(serialized.getBytes(StandardCharsets.UTF_8).length>65536) throw new IllegalArgumentException("Report oltre 64 KiB");
        tx.executeWithoutResult(t->{
            db.update("insert into gh_report(id,week_id,member_id,status,title,summary,evidence_json) values(?,?,?,?,?,?,?) on conflict(week_id,member_id) do nothing",
                    uuid(),week.id(),member,status,title,summary,serialized);

        });
    }

    public List<Report> reports(String memberId) {
        if("matteo-segalla".equals(memberId))return List.of();
        var primary=storedReports(memberId);
        if(!"matteo-galli".equals(memberId))return primary;
        // The legacy revenue lane stays separately stored to preserve the 64 KiB limit
        // and original report evidence. Only Galli may receive its merged view.
        var revenue=storedReports("matteo-segalla");
        var combined=new LinkedHashMap<String,Report>();
        for(var report:primary)combined.put(report.weekId(),report);
        for(var report:revenue)combined.merge(report.weekId(),new Report(report.id(),report.weekId(),memberId,
                report.status(),report.title(),report.summary(),report.evidence()),GrowthHubStore::combineGalliReports);
        return combined.values().stream().sorted(Comparator.comparing((Report r)->r.evidence().path("to").asText("")).reversed()).limit(8).toList();
    }

    static Report combineGalliReports(Report main,Report revenue) {
        var evidence=com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        if(main.evidence().isObject())evidence.setAll((com.fasterxml.jackson.databind.node.ObjectNode)main.evidence());
        revenue.evidence().fields().forEachRemaining(field->{
            if(!evidence.has(field.getKey()))evidence.set(field.getKey(),field.getValue());
        });
        // Preserve previous result checkpoints from either role without replacing Galli's.
        var a=main.evidence().path("resultUpdates");var b=revenue.evidence().path("resultUpdates");
        if(a.isObject()&&b.isObject()){
            var merged=((com.fasterxml.jackson.databind.node.ObjectNode)b).deepCopy();
            merged.setAll((com.fasterxml.jackson.databind.node.ObjectNode)a);evidence.set("resultUpdates",merged);
        }else if(a.isArray()&&b.isArray()){
            var merged=com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
            a.forEach(merged::add);b.forEach(item->{if(!java.util.stream.StreamSupport.stream(merged.spliterator(),false).anyMatch(item::equals))merged.add(item);});
            evidence.set("resultUpdates",merged);
        }
        String status=main.status().equals(revenue.status())?main.status():"PARTIAL";
        return new Report(main.id(),main.weekId(),"matteo-galli",status,"Performance, crescita e monetizzazione",
                "Commenti, crescita, ricavi, RPM/CPM e risultati delle ottimizzazioni.",evidence);
    }

    private List<Report> storedReports(String memberId) {
        return db.query("select r.* from gh_report r join gh_week w on w.id=r.week_id where r.member_id=? and w.expires_at>? order by w.week_start desc limit 8",
                this::report,memberId,now());
    }
    public List<Task> tasks(String memberId,String weekId) {
        if("matteo-segalla".equals(memberId))return List.of();
        return db.query("select t.* from gh_task t join gh_week w on w.id=t.week_id where t.member_id=? and t.week_id=? and w.expires_at>? and t.status<>'REJECTED' and t.kind not in ('MANUAL','VIDEO_THUMBNAIL') order by t.created_at,t.id limit 50",
                GrowthHubStore::task,memberId,weekId,now());
    }

    public record Overview(Member member,List<Report> reports,List<Task> tasks,int activeCount,int limit,JsonNode channelScore,JsonNode socialDashboard, List<HubAgenda.Slot> agenda, boolean schedulingAllowed,Map<String,LaneCapacity> proposalCapacity) {
        public Overview(Member member,List<Report> reports,List<Task> tasks,int activeCount,int limit,JsonNode channelScore,JsonNode socialDashboard,List<HubAgenda.Slot> agenda,boolean schedulingAllowed) {
            this(member,reports,tasks,activeCount,limit,channelScore,socialDashboard,agenda,schedulingAllowed,Map.of());
        }
    }
    public Overview overview(String memberId) {
        var member=member(memberId);
        if("matteo-segalla".equals(memberId))return new Overview(member,List.of(),List.of(),0,0,json.createObjectNode(),json.createObjectNode(),List.of(),schedulingAllowed());
        var tasks=db.query("""
                select t.* from gh_task t join gh_week w on w.id=t.week_id
                where t.member_id=? and w.expires_at>? and t.status<>'REJECTED' and t.kind not in ('MANUAL','VIDEO_THUMBNAIL')
                order by t.created_at desc,t.id limit 100
                """,GrowthHubStore::task,memberId,now());
        return new Overview(member,"filippo".equals(memberId)?List.of():reports(memberId),tasks,
                activeCount(memberId),proposalLimit(memberId),channelScore(),socialDashboard(memberId),
                HubAgenda.forMember(memberId,schedule()),schedulingAllowed(),currentCapacity(memberId));
    }

    private Map<String,LaneCapacity> currentCapacity(String member) {
        LocalDate start=LocalDate.now(clock.withZone(ZoneId.of("Europe/Rome"))).with(java.time.DayOfWeek.MONDAY);
        var ids=db.queryForList("select id from gh_week where week_start=? order by created_at desc limit 1",String.class,start);
        return ids.isEmpty()?Map.of():proposalCapacity(ids.getFirst(),member);
    }

    /** Persist compact evidence, never tasks or approvals. Existing review decisions are retained. */
    public void saveOpportunityInventory(Week week,String source,List<Map<String,Object>> rows) {
        if(!Set.of("CATALOG","YOUTUBE_COMMENT").contains(source))throw new IllegalArgumentException("Fonte non valida");
        if(rows.size()>2000)throw new IllegalArgumentException("Inventario oltre limite");
        var params=new ArrayList<Object[]>();
        for(var row:rows) {
            String id=Objects.toString(row.get("targetId"),"");
            if(id.isBlank()||id.length()>160)continue;
            try {
                String evidence=json.writeValueAsString(row);
                if(evidence.getBytes(StandardCharsets.UTF_8).length>8192)continue;
                double priority=row.get("priority") instanceof Number n?n.doubleValue():0;
                if(!Double.isFinite(priority))priority=0;
                params.add(new Object[]{week.id(),source,id,evidence,priority});
            }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalArgumentException("Evidenza non serializzabile",e);}
        }
        if(!params.isEmpty())db.batchUpdate("""
            insert into gh_opportunity(week_id,source,target_id,evidence_json,priority) values(?,?,?,cast(? as jsonb),?)
            on conflict(week_id,source,target_id) do update set evidence_json=excluded.evidence_json,priority=excluded.priority,updated_at=now()
            where gh_opportunity.review_state='NEW'
            """,params);
    }
    public Map<String,Object> opportunities(String weekId,String source,int page,int size) {
        if(!Set.of("CATALOG","ARCHIVE","YOUTUBE_COMMENT","INSTAGRAM_COMMENT").contains(source)||page<0||page>100||size<1||size>100)
            throw new IllegalArgumentException("Pagina o fonte non valida");
        var rows=db.query("""
            select target_id,evidence_json::text,priority,review_state,review_reason,updated_at from gh_opportunity
            where week_id=? and source=? order by priority desc,target_id limit ? offset ?
            """,(rs,i)->{
                var row=new LinkedHashMap<String,Object>();
                row.put("targetId",rs.getString(1));
                try{row.put("evidence",json.readTree(rs.getString(2)));}catch(Exception e){throw new java.sql.SQLException("Evidenza non leggibile",e);}
                row.put("priority",rs.getDouble(3));row.put("state",rs.getString(4));row.put("reason",rs.getString(5));row.put("updatedAt",rs.getObject(6,OffsetDateTime.class));
                return row;
            },weekId,source,size+1,(long)page*size);
        return Map.of("weekId",weekId,"source",source,"page",page,"hasNext",rows.size()>size,
                "items",rows.stream().limit(size).toList());
    }

    /** Shared editorial/analytics snapshot only; no private member task payloads or raw comments. */
    private JsonNode socialDashboard(String member) {
        var rows=db.query("""
            select d.evidence_json from gh_social_dashboard d join gh_week w on w.id=d.week_id
            where w.channel_id=(select channel_id from gh_week order by week_start desc limit 1)
            order by w.week_start desc limit 1
            """,(r,i)->{
                try{return json.readTree(r.getString(1));}catch(Exception e){throw new IllegalStateException("Analisi social non valida",e);}
            });
        var result=json.createObjectNode();
        if(rows.isEmpty())return result;
        var source=rows.getFirst();
        for(String field:List.of("updatedAt","instagramScore","comparison","suggestions","note"))
            if(source.has(field))result.set(field,source.get(field));
        if(Set.of("simone","filippo").contains(member)&&source.has("publications"))
            result.set("publications",source.get("publications"));
        if("simone".equals(member)&&source.has("captionAdvice"))result.set("captionAdvice",source.get("captionAdvice"));
        return result;
    }

    private int activeCount(String member) { return activeCount(member,null); }
    private int activeCount(String member,String lane) {
        String sql="""
                select count(*) from gh_task t join gh_week w on w.id=t.week_id
                where t.member_id=? and w.expires_at>? and t.kind<>'MANUAL' and (
                    (t.status='PENDING' and t.expires_at>?) or t.status='EXECUTING'
                    or (t.status='APPROVED' and ((t.kind='MANUAL' and t.expires_at>?)
                         or (t.kind<>'MANUAL' and greatest(t.execution_due_at,t.execution_retry_at)>?))))
                """;
        var args=new ArrayList<Object>(List.of(member,now(),now(),now(),now().minusHours(24)));
        if(lane!=null){sql+=" and ("+taskLaneSql()+")=?";args.add(lane);}
        Integer count=db.queryForObject(sql,Integer.class,args.toArray());
        return count==null?0:count;
    }

    private boolean canPropose(Week week,String member,String key) {
        int limit=laneLimit(member);
        String lane=proposalLane(member,key);
        if(limit==0)return false;
        if(communityLane(lane)){
            if(communityRemaining(weeklyCount(week.id(),member,"YOUTUBE_COMMUNITY"),weeklyCount(week.id(),member,"INSTAGRAM_COMMUNITY"),
                    activeCount(member,"YOUTUBE_COMMUNITY"),activeCount(member,"INSTAGRAM_COMMUNITY"))==0)return false;
        }else if(activeCount(member,lane)>=limit||weeklyCount(week.id(),member,lane)>=limit)return false;
        Integer duplicates=db.queryForObject("""
                select count(*) from gh_proposal_registry p
                where p.member_id=? and p.key_hash=? and (p.week_id=? or p.discarded_at>?)
                """,Integer.class,member,digest(key),week.id(),now().minusDays(15));
        if(duplicates!=null&&duplicates>0)return false;
        Integer active=db.queryForObject("""
                select count(*) from gh_task t join gh_week w on w.id=t.week_id
                where t.dedupe_key=? and w.expires_at>? and (
                    t.status='UNKNOWN' or (t.status='PENDING' and t.expires_at>?) or t.status='EXECUTING'
                    or (t.kind<>'COMMENT_REPLY' and t.kind<>'MANUAL' and t.status='APPLIED' and t.completed_at>?)
                    or (t.status='APPROVED' and ((t.kind='MANUAL' and t.expires_at>?)
                        or (t.kind<>'MANUAL' and greatest(t.execution_due_at,t.execution_retry_at)>?))))
                """,Integer.class,key,now(),now(),now().minusDays(14),now(),now().minusHours(24));
        return active==null||active==0;
    }

    public void assertCanStage(Week week,String member,String key) {
        if(!canPropose(week,member,key))
            throw new ResponseStatusException(CONFLICT,"Limite di "+(communityLane(proposalLane(member,key))?COMMUNITY_TARGET+" proposte community complessive":laneLimit(member)+" proposte per "+proposalLane(member,key))+", intervento già presente/scartato o periodo di osservazione di 14 giorni non concluso");
    }

    private boolean unchangedExpired(String member,TaskInput input) {
        Integer count=db.queryForObject("""
                select count(*) from gh_task t join gh_week w on w.id=t.week_id
                where t.member_id=? and t.dedupe_key=? and t.status='EXPIRED' and w.expires_at>?
                and t.reason=? and coalesce(t.before_text,'')=coalesce(?, '') and coalesce(t.after_text,'')=coalesce(?, '')
                """,Integer.class,member,input.key(),now(),input.reason(),input.beforeText(),input.afterText());
        return count!=null&&count>0;
    }

    private Task insertTask(Week week,String member,TaskInput input,String durable) {
        String id=uuid();
        var time=now();
        db.update("""
                insert into gh_proposal_registry(week_id,member_id,key_hash,created_at,lane)
                values(?,?,?,?,?)
                """,week.id(),member,digest(input.key()),time,proposalLane(member,input.key()));
        db.update("""
                insert into gh_task(id,week_id,member_id,kind,target_id,dedupe_key,title,reason,before_text,after_text,
                source_id,source_revision,source_choice,status,created_at,expires_at,durable_payload)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,'PENDING',?,?,?)
                """,id,week.id(),member,input.kind(),input.targetId(),input.key(),input.title(),input.reason(),input.beforeText(),
                input.afterText(),input.sourceId(),input.sourceRevision(),input.sourceChoice(),time,GrowthHubCoordinator.taskApprovalExpiry(week,input.kind()),durable);
        // Mark evidence as proposed only after the actual PENDING task exists, in the same transaction.
        if(Set.of("VIDEO_TITLE","VIDEO_DESCRIPTION").contains(input.kind())) {
            db.update("update gh_opportunity set review_state='PROPOSED',review_reason=?,updated_at=now() where week_id=? and source in ('CATALOG','ARCHIVE') and target_id=?",
                    "PENDING task "+id,week.id(),input.targetId());
        } else if("COMMENT_REPLY".equals(input.kind())) {
            db.update("update gh_opportunity set review_state='PROPOSED',review_reason=?,updated_at=now() where week_id=? and source='YOUTUBE_COMMENT' and target_id=?",
                    "PENDING task "+id,week.id(),input.targetId());
        } else if(Set.of("IG_COMMENT_REPLY","IG_COMMENT_HIDE").contains(input.kind())) {
            db.update("update gh_opportunity set review_state='PROPOSED',review_reason=?,updated_at=now() where week_id=? and source='INSTAGRAM_COMMENT' and target_id=?",
                    "PENDING task "+id,week.id(),input.targetId());
        }
        return findTask(id);
    }

    public Task stage(Week week,String member,TaskInput input) { return stage(week,member,input,null); }
    public Task stage(Week week,String member,TaskInput input,Object payload) {
        String encoded=null;
        if(payload!=null) {
            try { encoded=json.writeValueAsString(payload); }
            catch(Exception e) { throw new IllegalArgumentException("Bozza non serializzabile",e); }
            if(encoded.getBytes(StandardCharsets.UTF_8).length>65536)throw new IllegalArgumentException("Bozza oltre 64 KiB");
        }
        final String durable=encoded;
        if(!GrowthHubCoordinator.supportsAction(member,input.kind())||input.beforeText()==null||input.afterText()==null||input.afterText().isBlank()||input.beforeText().equals(input.afterText()))
            throw new ResponseStatusException(BAD_REQUEST,"Serve una modifica automatica concreta con prima e dopo differenti");
        return tx.execute(s->{
            var locked=one(db.query("select * from gh_week where id=? for update",GrowthHubStore::week,week.id()),"Settimana non trovata");
            if(!List.of("READY","PARTIAL").contains(locked.status())||!now().isBefore(GrowthHubCoordinator.taskExecutionAt(locked,input.kind())))
                throw new ResponseStatusException(CONFLICT,"Finestra nuove proposte chiusa");
            lockMember(member);
            assertCanStage(locked,member,input.key());
            if(unchangedExpired(member,input))throw new ResponseStatusException(CONFLICT,"Proposta scaduta identica: serve una nuova valutazione basata sui dati attuali");
            return insertTask(locked,member,input,durable);
        });
    }
    Instant publicationDeadline(String id) {
        String value=db.queryForObject("select cast(durable_payload as jsonb)->>'publishBefore' from gh_task where id=?",
                String.class,id);
        return value==null?null:Instant.parse(value);
    }

    /** Read only an execution-claimed revision; never expose payloads through team APIs. */
    public <T> T executionPayload(Task task,Class<T> type) {
        String body=db.queryForObject("select durable_payload from gh_task where id=? and status='EXECUTING' and revision=?",String.class,task.id(),task.revision());
        if(body==null)throw new IllegalStateException("Bozza persistente mancante");
        try { return json.readValue(body,type); } catch(Exception e) { throw new IllegalStateException("Bozza persistente non valida",e); }
    }

    public void saveChannelScore(String channel, Object score) {
        try {
            String encoded=json.writeValueAsString(score);
            if(encoded.getBytes(StandardCharsets.UTF_8).length>16384)throw new IllegalArgumentException("Score oltre limite");
            db.update("insert into gh_channel_score(id,channel_id,evidence_json,updated_at) values(1,?,?,?) on conflict(id) do update set channel_id=excluded.channel_id,evidence_json=excluded.evidence_json,updated_at=excluded.updated_at",channel,encoded,now());
        }catch(Exception e){throw new IllegalStateException("Valutazione canale non salvata",e);}
    }

    public JsonNode channelScore() {
        var rows=db.query("select evidence_json from gh_channel_score where id=1 and channel_id=(select channel_id from gh_week order by week_start desc limit 1)",(r,i)->{
            try{return json.readTree(r.getString(1));}catch(Exception e){throw new IllegalStateException("Valutazione non valida",e);}
        });
        return rows.isEmpty()?json.createObjectNode():rows.getFirst();
    }
    private Task findTask(String id) {
        return one(db.query("select * from gh_task where id=?",GrowthHubStore::task,id),"Attività non trovata");
    }
    private void audit(Task t,String actor,String event) {
        db.update("insert into gh_audit(id,week_id,task_id,member_id,revision,event) values(?,?,?,?,?,?)",
                uuid(),t.weekId(),t.id(),actor,t.revision(),event);
    }

    /** Only the authenticated community assignee can edit a still-pending reply. */
    static boolean editableReply(String member,String kind) {
        return "matteo-galli".equals(member)&&Set.of("COMMENT_REPLY","IG_COMMENT_REPLY").contains(kind);
    }

    static String validateEditedReply(String kind,String reply,String original) {
        int max="IG_COMMENT_REPLY".equals(kind)?1000:2000;
        String checked=Objects.toString(reply,"").strip();
        if(checked.isBlank()||checked.length()>max||checked.equals(original))
            throw new ResponseStatusException(BAD_REQUEST,"Risposta non valida: da 1 a "+max+" caratteri, diversa dal commento originale");
        return checked;
    }

    public Task editReply(Member member,String id,int revision,String reply) {
        if(!"matteo-galli".equals(member.id()))throw new ResponseStatusException(FORBIDDEN,"Solo Matteo Galli può modificare le risposte");
        return tx.execute(s->{
            lockMember(member.id());
            var task=one(db.query("select * from gh_task where id=? and member_id=? for update",GrowthHubStore::task,id,member.id()),"Attività non trovata");
            var week=week(task.weekId());
            if(task.revision()!=revision)throw new ResponseStatusException(CONFLICT,"Revisione non aggiornata");
            if(!editableReply(member.id(),task.kind())||!"PENDING".equals(task.status())
                    ||!List.of("READY","PARTIAL").contains(week.status())||!now().isBefore(task.expiresAt())
                    ||!now().isBefore(GrowthHubCoordinator.taskExecutionAt(week,task.kind())))
                throw new ResponseStatusException(CONFLICT,"Risposta non modificabile: serve una proposta in attesa, non scaduta");
            String edited=validateEditedReply(task.kind(),reply,task.beforeText());
            if(edited.equals(task.afterText()))return task;
            String payload=db.queryForObject("select durable_payload from gh_task where id=?",String.class,id);
            String next;
            try {
                if("IG_COMMENT_REPLY".equals(task.kind())) {
                    var d=json.readValue(payload,GrowthHubInstagram.Draft.class);
                    // Preserve and verify all provider identifiers and the original comment.
                    if(!GrowthHubCoordinator.sameApproval(task,GrowthHubCoordinator.instagramInput(d,task.reason())))
                        throw new ResponseStatusException(CONFLICT,"Bozza Instagram non coerente");
                    next=json.writeValueAsString(new GrowthHubInstagram.Draft(d.id(),d.owner(),d.media(),d.comment(),d.action(),d.before(),edited));
                } else {
                    // The local YouTube draft is immutable until the approved execution. Store
                    // its original exact text once, so subsequent edits still validate the source.
                    String source=payload==null?task.afterText():json.readTree(payload).path("sourceReply").asText(null);
                    if(source==null||source.isBlank())throw new ResponseStatusException(CONFLICT,"Bozza YouTube non coerente");
                    next=json.writeValueAsString(Map.of("sourceReply",source));
                }
            }catch(ResponseStatusException e){throw e;}
            catch(Exception e){throw new ResponseStatusException(CONFLICT,"Bozza della risposta non leggibile",e);}
            if(db.update("update gh_task set after_text=?,durable_payload=?,revision=revision+1 where id=? and revision=? and status='PENDING'",edited,next,id,revision)!=1)
                throw new ResponseStatusException(CONFLICT,"Revisione non aggiornata");
            var updated=findTask(id);audit(updated,member.id(),"REPLY_EDITED");return updated;
        });
    }

    /** Source reply is only read from the exact execution-claimed revision; legacy drafts use the task text. */
    String executionSourceReply(Task task) {
        String body=db.queryForObject("select durable_payload from gh_task where id=? and status='EXECUTING' and revision=?",String.class,task.id(),task.revision());
        if(body==null)return task.afterText();
        try {
            String source=json.readTree(body).path("sourceReply").asText(null);
            if(source==null||source.isBlank())throw new IllegalStateException("Testo sorgente mancante");
            return source;
        }catch(Exception e){throw new IllegalStateException("Bozza YouTube non valida",e);}
    }

    public Task decide(Member member,String id,int revision,String decision) {
        return decide(member,id,revision,decision,null);
    }
    public Task decide(Member member,String id,int revision,String decision,String choice) {
        if(decision==null||!Set.of("APPROVED","REJECTED","DONE").contains(decision))
            throw new ResponseStatusException(BAD_REQUEST,"Decisione non valida");
        var result=tx.execute(s->{
            lockMember(member.id());
            var task=one(db.query("select * from gh_task where id=? and member_id=? for update",GrowthHubStore::task,id,member.id()),"Attività non trovata");
            var week=week(task.weekId());
            if(task.revision()!=revision) throw new ResponseStatusException(CONFLICT,"Revisione non aggiornata");
            if(!List.of("READY","PARTIAL").contains(week.status()))
                throw new ResponseStatusException(CONFLICT,"Report non disponibile");
            boolean manual="MANUAL".equals(task.kind());
            if(manual||!GrowthHubCoordinator.supportsAction(member.id(),task.kind()))throw new ResponseStatusException(CONFLICT,"Modifica non supportata per questo profilo");
            var time=now();
            if(("PENDING".equals(task.status())||manual)&&!time.isBefore(task.expiresAt()))
                throw new ResponseStatusException(CONFLICT,"Proposta scaduta: attendi una nuova valutazione");
            if(!manual&&"APPROVED".equals(task.status())&&task.executionDueAt()!=null&&!time.isBefore(task.executionDueAt()))
                throw new ResponseStatusException(CONFLICT,"Esecuzione già in coda");
            if("DONE".equals(decision)) {
                if(!manual||!"APPROVED".equals(task.status())) throw new ResponseStatusException(CONFLICT,"Solo attività manuale approvata");
            } else if(!List.of("PENDING","APPROVED").contains(task.status()))
                throw new ResponseStatusException(CONFLICT,"Attività non modificabile");
            if("APPROVED".equals(decision)&&"APPROVED".equals(task.status()))return task;
            OffsetDateTime due=null;
            if(!manual&&"APPROVED".equals(decision)) {
                Instant deadline="VIDEO_TITLE".equals(task.kind())?publicationDeadline(id):null;
                due=GrowthHubCoordinator.taskExecutionAt(week,task.kind());
                if(!time.isBefore(due))
                    throw new ResponseStatusException(CONFLICT,"Approvazioni chiuse per il batch previsto");
                if(deadline!=null&&!deadline.isAfter(due.toInstant()))
                    throw new ResponseStatusException(CONFLICT,"Il video esce prima del batch domenicale");
                if(!due.plusHours(24).isBefore(week.expiresAt()))
                    throw new ResponseStatusException(CONFLICT,"Finestra residua insufficiente; richiedi una nuova proposta");
            }
            db.update("update gh_task set status=?,revision=revision+1,decided_at=?,decided_by=?,completed_at=?,execution_due_at=?,execution_retry_at=null where id=? and revision=?",
                    decision,"DONE".equals(decision)?task.decidedAt():time,member.id(),"DONE".equals(decision)?time:null,due,id,revision);
            var updated=findTask(id);audit(updated,member.id(),decision);
            if("REJECTED".equals(decision)) {
                String key=db.queryForObject("select dedupe_key from gh_task where id=?",String.class,id);
                db.update("update gh_proposal_registry set discarded_at=? where week_id=? and key_hash=?",time,task.weekId(),digest(key));
                db.update("delete from gh_task where id=? and status='REJECTED'",id);
            }
            return updated;
        });
        queueChanged.set(true);
        return result;
    }

    public boolean consumeQueueChange() { return queueChanged.getAndSet(false); }

    public OffsetDateTime nextDue() {
        return db.queryForObject("""
                select min(greatest(t.execution_due_at,t.execution_retry_at)) from gh_task t join gh_week w on w.id=t.week_id
                join gh_member m on m.id=t.member_id where t.status='APPROVED' and t.kind not in ('MANUAL','VIDEO_THUMBNAIL')
                and m.active=true and w.expires_at>? and greatest(t.execution_due_at,t.execution_retry_at)>? and w.status in ('READY','PARTIAL')
                """,OffsetDateTime.class,now(),now().minusHours(24));
    }

    public Optional<Task> claimNext() {
        return tx.execute(s->{
            var rows=db.query("""
                    select t.* from gh_task t join gh_week w on w.id=t.week_id join gh_member m on m.id=t.member_id
                    where t.status='APPROVED' and t.kind not in ('MANUAL','VIDEO_THUMBNAIL') and m.active=true
                    and extract(isodow from t.execution_due_at at time zone 'Europe/Rome')=extract(isodow from now() at time zone 'Europe/Rome')
                    and t.decided_by=t.member_id and t.decided_at<t.execution_due_at
                    and greatest(t.execution_due_at,t.execution_retry_at)<=?
                    and exists(select 1 from gh_schedule where id=1 and enabled)
                    and not exists(select 1 from gh_automation_health where blocked_at is not null)
                    and greatest(t.execution_due_at,t.execution_retry_at)>? and w.expires_at>? and w.status in ('READY','PARTIAL')
                    order by greatest(t.execution_due_at,t.execution_retry_at),t.created_at,t.id limit 1 for update of t skip locked
                    """,GrowthHubStore::task,now(),now().minusHours(24),now());
            if(rows.isEmpty())return Optional.empty();
            var t=rows.getFirst();
            int n=db.update("update gh_task set status='EXECUTING',execution_started_at=?,revision=revision+1 where id=? and status='APPROVED' and revision=?",
                    now(),t.id(),t.revision());
            if(n!=1)return Optional.empty();
            var claimed=findTask(t.id());audit(claimed,t.memberId(),"EXECUTING");return Optional.of(claimed);
        });
    }
    public void finishTask(Task t,String state,String code) { finishTask(t,state,code,null); }
    public void finishTask(Task t,String state,String code,String providerId) {
        if(!Set.of("APPLIED","DRY_RUN","STALE","FAILED","UNKNOWN").contains(state))throw new IllegalArgumentException("Stato finale non valido");
        tx.executeWithoutResult(s->{
            int n=db.update("update gh_task set status=?,result_code=?,provider_result_id=?,completed_at=?,execution_retry_at=null,revision=revision+1 where id=? and status='EXECUTING' and revision=?",
                    state,code,providerId,now(),t.id(),t.revision());
            if(n==1){
                if("VIDEO_THUMBNAIL".equals(t.kind())&&"APPLIED".equals(state))db.update("delete from gh_thumbnail_image where task_id=?",t.id());
                audit(findTask(t.id()),t.memberId(),state);
                if("APPLIED".equals(state))db.update("update gh_week set expires_at=greatest(expires_at,?) where id=?",now().plusDays(28),t.weekId());
            }
        });
    }

    void deferTask(Task task, OffsetDateTime retryAt) {
        var next=GrowthHubCoordinator.nextLaneRetry(task.executionDueAt(),retryAt,task.kind());
        tx.executeWithoutResult(t -> {
            int updated = db.update("""
                    update gh_task set status='APPROVED',result_code='API_BUDGET',execution_retry_at=?,
                        execution_started_at=null,revision=revision+1
                    where id=? and status='EXECUTING' and revision=?
                    """, next, task.id(), task.revision());
            if (updated == 1) {
                db.update("update gh_week set expires_at=greatest(expires_at,?) where id=?",next.plusDays(28),task.weekId());
                audit(findTask(task.id()), task.memberId(), "API_BUDGET");
            }
        });
    }

    void observeCompletedBatches() {
        record Batch(OffsetDateTime slot, boolean active, boolean failed, boolean applied) {}
        var batches = db.query("""
                select execution_due_at, bool_or(status in ('APPROVED','EXECUTING')) as active,
                       bool_or(status in ('FAILED','UNKNOWN')) as failed, bool_or(status='APPLIED') as applied
                from gh_task cross join gh_automation_health
                where job='EXECUTION' and blocked_at is null and execution_due_at>=observed_after
                    and (last_slot is null or execution_due_at>last_slot) and execution_due_at<=?
                group by execution_due_at
                order by execution_due_at
                """, (r, i) -> new Batch(r.getObject(1, OffsetDateTime.class), r.getBoolean(2), r.getBoolean(3), r.getBoolean(4)), now());
        for (var batch : batches) {
            if (batch.active()) break;
            recordAutomationRun("EXECUTION", batch.slot(),
                    batch.failed() ? "FAILED" : batch.applied() ? "SUCCEEDED" : "SKIPPED",
                    batch.failed() ? "BATCH_INCOMPLETE" : null);
        }
    }

    void expirePendingProposals() {
        var time=now();
        tx.executeWithoutResult(txStatus->{
            var expired=db.query("""
                    update gh_task set status='EXPIRED',result_code='WINDOW_EXPIRED',completed_at=?,revision=revision+1
                    where status='PENDING' and expires_at<=? returning *
                    """,GrowthHubStore::task,time,time);
            cleanExpiredTasks(expired);
        });
    }

    private void cleanExpiredTasks(List<Task> tasks) {
        tasks.forEach(task->{
            audit(task,task.memberId(),"EXPIRED");
            if("VIDEO_THUMBNAIL".equals(task.kind()))db.update("delete from gh_thumbnail_image where task_id=?",task.id());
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
                    where ((status='PENDING' or (status='APPROVED' and kind='MANUAL')) and expires_at<=?)
                    or (status='APPROVED' and kind<>'MANUAL' and greatest(execution_due_at,execution_retry_at)<=?) returning *
                    """,GrowthHubStore::task,time,time,time.minusHours(24));
            cleanExpiredTasks(expired);
        });
    }

    public void maintenance() {
        recoverExecution();
        var time = now();
        tx.executeWithoutResult(t -> {
            var interrupted = db.query("""
                    update gh_week set status='FAILED',finished_at=?
                    where status='GENERATING' and report_retry_at is null
                        and coalesce(report_started_at,created_at)<? returning *
                    """, GrowthHubStore::week, time, time.minusHours(2));
            for (var week : interrupted) recordAutomationRun("REPORT", week.scheduledAt(), "FAILED", "INTERRUPTED");
            db.update("""
                    update gh_week set status='PARTIAL',finished_at=?,report_retry_at=null
                    where status='GENERATING' and report_retry_at is not null and execute_at<=?
                    """, time, time);
            db.update("delete from gh_week where expires_at<=?", time);
            db.update("delete from gh_api_usage where quota_day<?", time.toLocalDate().minusDays(45));
        });
    }
}

