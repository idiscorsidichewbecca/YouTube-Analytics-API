package it.chewbecca.youtubeanalytics.growthhub;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.*;
import it.chewbecca.youtubeanalytics.oauth.CredentialCryptoService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.CacheControl;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/growth-hub/push")
@ConditionalOnProperty(name="app.growth-hub.enabled",havingValue="true")
public class HubPush {
    private final GrowthHubStore store;
    private final JdbcTemplate db;
    private final CredentialCryptoService crypto;
    private final Clock clock;
    private volatile ECKey key;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(
        Thread.ofPlatform().daemon(true).name("hub-reminders").factory());
    private static class Client {
        static final HttpClient HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    }
    public HubPush(GrowthHubStore store, CredentialCryptoService crypto, Clock clock) {
        this.store=store; this.db=store.hubDatabase(); this.crypto=crypto; this.clock=clock;
    }
    @PostConstruct void start() { worker.scheduleWithFixedDelay(this::tick,12,45,TimeUnit.SECONDS); }
    @PreDestroy void stop() { worker.shutdownNow(); }

    // Only browser push services. Never follow redirects or send requests to arbitrary URLs.
    static URI endpoint(String value) {
        if(value!=null && value.length()<=2048) {
            try {
                URI u=URI.create(value);
                if("https".equals(u.getScheme()) && u.getHost()!=null && u.getHost().equals(u.getRawAuthority())
                    && u.getRawFragment()==null && u.getRawPath().length()>1
                    && (Set.of("fcm.googleapis.com","updates.push.services.mozilla.com","web.push.apple.com",
                        "push.apple.com","wns.windows.com").contains(u.getHost())
                        || u.getHost().endsWith(".push.apple.com") || u.getHost().endsWith(".notify.windows.com"))) return u;
            } catch(IllegalArgumentException ignored) {}
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Servizio push non supportato");
    }
    private synchronized ECKey signingKey() throws Exception {
        if(key==null) {
            var keys=db.queryForList("select encrypted_key from gh_push_key where id=1",String.class);
            if(keys.isEmpty()) {
                var generated=new ECKeyGenerator(Curve.P_256).generate();
                db.update("insert into gh_push_key(id,encrypted_key) values(1,?) on conflict(id) do nothing",
                    crypto.encrypt(generated.toJSONString()));
            }
            key=ECKey.parse(crypto.decrypt(db.queryForObject("select encrypted_key from gh_push_key where id=1",String.class)));
        }
        return key;
    }
    static String publicKey(ECKey k) {
        byte[] raw=ByteBuffer.allocate(65).put((byte)4).put(k.getX().decode()).put(k.getY().decode()).array();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }
    private static ResponseEntity<?> response(Object body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
    public record Device(String endpoint, Set<String> topics) {}
    @PostMapping("/preferences")
    public ResponseEntity<?> preferences(@RequestHeader("X-Growth-Token") String token,@RequestBody Device request) throws Exception {
        var member=store.sessionMember(token);
        List<String> topics=List.of();
        if(request.endpoint()!=null) {
            var values=db.queryForList("select topics from gh_push_device where device_hash=? and member_id=?",
                String.class,GrowthHubStore.digest(endpoint(request.endpoint()).toString()),member.id());
            if(!values.isEmpty())topics=List.of(values.getFirst().split(","));
        }
        return response(Map.of("key",publicKey(signingKey()),"topics",topics));
    }
    @PutMapping("/preferences")
    public ResponseEntity<?> save(@RequestHeader("X-Growth-Token") String token,@RequestBody Device request) {
        String member=store.sessionMember(token).id();
        String url=endpoint(request.endpoint()).toString();
        String id=GrowthHubStore.digest(url);
        var allowed=HubAgenda.forMember(member,store.schedule()).stream().map(HubAgenda.Slot::id).toList();
        if(request.topics()==null || !allowed.containsAll(request.topics()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Promemoria non disponibile");
        if(request.topics().isEmpty()) {
            db.update("delete from gh_push_device where device_hash=? and member_id=?",id,member);
        } else {
            db.update("""
                insert into gh_push_device(device_hash,member_id,encrypted_endpoint,topics) values(?,?,?,?)
                on conflict(device_hash) do update set member_id=excluded.member_id, topics=excluded.topics,
                   encrypted_endpoint=excluded.encrypted_endpoint, updated_at=now(), last_title=null
                """,id,member,crypto.encrypt(url),String.join(",",request.topics()));
        }
        return response(Map.of("topics",request.topics()));
    }

    // A push carries no user data. The worker can fetch only a short event label
    // using the high-entropy subscription capability, never quizzes or session tokens.
    @PostMapping("/notice")
    public ResponseEntity<?> notice(@RequestBody Device request) {
        var notices=db.queryForList("""
            select last_title from gh_push_device where device_hash=? and last_title is not null
            and last_sent>now()-interval '30 minutes'
            """,String.class,GrowthHubStore.digest(endpoint(request.endpoint()).toString()));
        return response(Map.of("title",notices.isEmpty()?"Promemoria del Growth Hub":notices.getFirst()));
    }

    record Target(String hash,String member,String encrypted,String topics,String last) {}
    void tick() {
        try {
            var targets=db.query("""
                select d.* from gh_push_device d join gh_member m on m.id=d.member_id and m.active
                """,(r,i)->new Target(r.getString("device_hash"),r.getString("member_id"),
                    r.getString("encrypted_endpoint"),r.getString("topics"),r.getString("last_event")));
            if(targets.isEmpty() || !store.schedulingAllowed())return;
            var now=clock.instant().atZone(HubAgenda.ROME);
            var schedule=store.schedule();
            for(var target:targets) {
                try { remind(target,now,schedule); }
                catch(InterruptedException e) { Thread.currentThread().interrupt(); return; }
                catch(Exception e) { warn(e); }
            }
        } catch(Exception e) { warn(e); }
    }
    private static void warn(Exception e) {
        LoggerFactory.getLogger(HubPush.class).warn("hub_reminder issue={}",e.getClass().getSimpleName());
    }
    private void remind(Target target,ZonedDateTime now,GrowthHubStore.Schedule schedule) throws Exception {
        var selected=Arrays.asList(target.topics().split(","));
        var due=HubAgenda.forMember(target.member(),schedule).stream()
            .filter(slot->selected.contains(slot.id()) && slot.due(now)).toList();
        if(due.isEmpty())return;
        String event=now.toLocalDate()+":"+due.stream().map(HubAgenda.Slot::id).collect(Collectors.joining(","));
        if(event.equals(target.last()))return;
        if("filippo".equals(target.member()) && !Boolean.TRUE.equals(db.queryForObject(
            "select exists(select 1 from gh_filippo_quiz where week_start=?)",Boolean.class,HubAgenda.week(now.toInstant()))))return;
        String title=due.stream().map(s->"QUIZ".equals(s.id())?"I 4 quiz Star Wars sono pronti":s.title())
            .collect(Collectors.joining(" · "));
        if(title.length()>150)title="Promemoria del Growth Hub";
        var uri=endpoint(crypto.decrypt(target.encrypted()));
        var request=pushRequest(uri,signingKey(),now.toInstant());
        int claimed=db.update("""
            update gh_push_device set last_event=?, last_title=?, last_sent=now()
            where device_hash=? and member_id=? and topics=? and last_event is not distinct from ?
            """,event,title,target.hash(),target.member(),target.topics(),target.last());
        if(claimed!=1)return;
        int code;
        try {
            code=Client.HTTP.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch(java.io.IOException e) { release(target,event); throw e; }
        if(code==404 || code==410) {
            db.update("delete from gh_push_device where device_hash=? and last_event=?",target.hash(),event);
        } else if(code<200 || code>=300) {
            if(code>=500 || code==429)release(target,event);
            LoggerFactory.getLogger(HubPush.class).warn("hub_reminder status={}",code);
        }
    }
    private void release(Target target,String event) {
        db.update("update gh_push_device set last_event=?,last_title=null where device_hash=? and last_event=?",
            target.last(),target.hash(),event);
    }
    static HttpRequest pushRequest(URI uri,ECKey key,Instant now) throws JOSEException {
        var claims=new JWTClaimsSet.Builder().audience("https://"+uri.getHost())
            .subject("https://youtube-analytics-api.onrender.com/hub/")
            .expirationTime(Date.from(now.plusSeconds(3600))).build();
        var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).type(JOSEObjectType.JWT).build(),claims);
        jwt.sign(new ECDSASigner(key));
        return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8))
            .header("Authorization","vapid t="+jwt.serialize()+", k="+publicKey(key))
            .header("TTL","600").header("Urgency","normal").POST(HttpRequest.BodyPublishers.noBody()).build();
    }
}
