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
    private final HubYouTubeFeed youtube;
    private Instant nextFeedCheck=Instant.EPOCH;
    private List<HubYouTubeFeed.Video> publicVideos=List.of();
    private volatile ECKey key;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(
        Thread.ofPlatform().daemon(true).name("hub-reminders").factory());
    private static class Client {
        static final HttpClient HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    }
    public HubPush(GrowthHubStore store, CredentialCryptoService crypto, Clock clock, HubYouTubeFeed youtube) {
        this.store=store; this.db=store.hubDatabase(); this.crypto=crypto; this.clock=clock;this.youtube=youtube;
    }
    @org.springframework.beans.factory.annotation.Value("${app.schedulers.enabled:true}")
    private boolean schedulersEnabled = true;

    @PostConstruct void start() {
        if (schedulersEnabled) {
            worker.scheduleWithFixedDelay(this::checkLocal,12,45,TimeUnit.SECONDS);
        }
    }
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
            if(!values.isEmpty()){
                var allowed=HubAgenda.forMember(member.id(),store.schedule()).stream().map(HubAgenda.Slot::id).toList();
                topics=Arrays.stream(values.getFirst().split(",")).filter(allowed::contains).toList();
            }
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
                insert into gh_push_device(device_hash,member_id,encrypted_endpoint,topics,youtube_since)
                values(?,?,?,?,case when ? then now() else null end)
                on conflict(device_hash) do update set member_id=excluded.member_id, topics=excluded.topics,
                   encrypted_endpoint=excluded.encrypted_endpoint, updated_at=now(), last_title=null,last_notice_id=null,
                   youtube_since=case when excluded.youtube_since is null then null
                     when gh_push_device.member_id=excluded.member_id and gh_push_device.youtube_since is not null
                     then gh_push_device.youtube_since else excluded.youtube_since end
                """,id,member,crypto.encrypt(url),String.join(",",request.topics()),request.topics().contains("NEW_YOUTUBE_VIDEO"));
        }
        preferencesChanged.set(true);
        return response(Map.of("topics",request.topics()));
    }

    // A push carries no user data. The worker can fetch only a short event label
    // using the high-entropy subscription capability, never quizzes or session tokens.
    @PostMapping("/notice")
    public ResponseEntity<?> notice(@RequestBody Device request) {
        var notices=db.query("""
            select last_title,last_notice_id from gh_push_device where device_hash=? and member_id<>'matteo-segalla' and last_title is not null
            and last_sent>now()-interval '30 minutes'
            """,(r,i)->Map.of("title",r.getString("last_title"),"tag",Objects.toString(r.getString("last_notice_id"),r.getString("last_title"))),GrowthHubStore.digest(endpoint(request.endpoint()).toString()));
        return response(notices.isEmpty()?Map.of("title","Promemoria del Growth Hub","tag","growth-hub"):notices.getFirst());
    }

    record Target(String hash,String member,String encrypted,String topics,String last,OffsetDateTime youtubeSince) {
        boolean wantsVideos(){return "matteo-galli".equals(member)&&youtubeSince!=null&&Arrays.asList(topics.split(",")).contains("NEW_YOUTUBE_VIDEO");}
    }
    // Only the public feed is polled frequently. Authorization and deduplication
    // are always rechecked in Postgres before sending a notification.
    private final java.util.concurrent.atomic.AtomicBoolean preferencesChanged=new java.util.concurrent.atomic.AtomicBoolean(true);
    private long checkedHour=Long.MIN_VALUE, calendarVersion=-1;
    private GrowthHubStore.Schedule calendar;
    private List<Target> subscribers=List.of();
    private List<HubYouTubeFeed.Video> lastFeed=List.of();
    void checkLocal() {
        try {
            var now=clock.instant().atZone(HubAgenda.ROME);
            long hour=now.toEpochSecond()/3600, version=store.calendarRevision();
            boolean changed=preferencesChanged.getAndSet(false);
            if(changed || hour!=checkedHour){lastFeed=List.of();nextFeedCheck=Instant.EPOCH;}
            if(!changed && checkedHour==hour && calendarVersion==version && calendar!=null){
                boolean reminder=subscribers.stream().anyMatch(t->{
                    var topics=Arrays.asList(t.topics().split(","));
                    var ids=HubAgenda.forMember(t.member(),calendar).stream()
                        .filter(s->topics.contains(s.id()) && s.due(now)).map(HubAgenda.Slot::id).toList();
                    return !ids.isEmpty() && !(now.toLocalDate()+":"+String.join(",",ids)).equals(t.last());
                });
                if(!reminder && publicVideos.isEmpty()){
                    if(subscribers.stream().noneMatch(Target::wantsVideos) || now.toInstant().isBefore(nextFeedCheck))return;
                    nextFeedCheck=now.toInstant().plus(Duration.ofMinutes(5));
                    var feed=youtube.read().stream().filter(v->!v.published().isAfter(now.toInstant())).toList();
                    if(feed.equals(lastFeed))return;
                    nextFeedCheck=Instant.EPOCH;
                }
            }
            tick();
            checkedHour=hour;
            calendarVersion=version;
        } catch(InterruptedException e){Thread.currentThread().interrupt();}
          catch(Exception e){warn(e);}
    }
    void tick() {
        try {
            var targets=db.query("""
                select d.* from gh_push_device d join gh_member m on m.id=d.member_id and m.active
                where d.member_id<>'matteo-segalla' and d.topics<>''
                """,(r,i)->new Target(r.getString("device_hash"),r.getString("member_id"),
                    r.getString("encrypted_endpoint"),r.getString("topics"),r.getString("last_event"),r.getObject("youtube_since",OffsetDateTime.class)));
            subscribers=targets;
            calendar=store.schedule();
            if(targets.isEmpty() || !store.schedulingAllowed()){subscribers=List.of();publicVideos=List.of();return;}
            var now=clock.instant().atZone(HubAgenda.ROME);
            var schedule=calendar;
            if(targets.stream().anyMatch(Target::wantsVideos)&&!now.toInstant().isBefore(nextFeedCheck)) {
                nextFeedCheck=now.toInstant().plus(Duration.ofMinutes(5));
                try { refreshVideos(targets,now.toInstant()); }
                catch(InterruptedException e){Thread.currentThread().interrupt();return;}
                catch(Exception e){LoggerFactory.getLogger(HubPush.class).warn("hub_youtube_feed issue={}",e.getClass().getSimpleName());}
            }
            boolean attempted=false;
            for(var target:targets) {
                try { if(!notifyVideo(target,now.toInstant()))remind(target,now,schedule); else attempted=true; }
                catch(InterruptedException e) { Thread.currentThread().interrupt(); return; }
                catch(Exception e) { warn(e); }
            }
            if(!attempted)publicVideos=List.of();
        } catch(Exception e) { calendar=null; warn(e); }
    }
    private void refreshVideos(List<Target> targets,Instant now) throws Exception {
        var feed=youtube.read().stream().filter(v->!v.published().isAfter(now)).toList();
        var candidates=feed.stream().filter(v->!v.published().isAfter(now)&&targets.stream()
            .anyMatch(t->eligible(t,v)&&!delivered(t.hash(),v.id()))).toList();
        publicVideos=youtube.verify(candidates,now);
        if(candidates.isEmpty())lastFeed=feed;
    }
    static boolean eligible(Target target,HubYouTubeFeed.Video video) {
        return target.wantsVideos()&&video.published().isAfter(target.youtubeSince().toInstant());
    }
    private boolean delivered(String device,String video) {
        return Boolean.TRUE.equals(db.queryForObject("""
            select exists(select 1 from gh_push_youtube_sent where device_hash=? and video_id=? and sent_at is not null)
            """,Boolean.class,device,video));
    }
    private boolean notifyVideo(Target target,Instant now) throws Exception {
        if(!target.wantsVideos())return false;
        for(var video:publicVideos) {
            if(!eligible(target,video)||delivered(target.hash(),video.id()))continue;
            // Atomic lease avoids duplicate sends across overlapping deploys; retry uncertain failures after ten minutes.
            int claimed=db.update("""
                insert into gh_push_youtube_sent(device_hash,video_id,claimed_at)
                select device_hash,?,now() from gh_push_device
                where device_hash=? and member_id='matteo-galli' and youtube_since<?
                  and 'NEW_YOUTUBE_VIDEO'=any(string_to_array(topics,','))
                on conflict(device_hash,video_id) do update set claimed_at=now()
                where gh_push_youtube_sent.sent_at is null and gh_push_youtube_sent.claimed_at<now()-interval '10 minutes'
                """,video.id(),target.hash(),OffsetDateTime.ofInstant(video.published(),ZoneOffset.UTC));
            if(claimed!=1)continue;
            String title="È uscito un nuovo video su YouTube: "+video.title();
            if(title.length()>145)title=title.substring(0,142)+"…";
            int ready=db.update("""
                update gh_push_device set last_title=?,last_notice_id=?,last_sent=now()
                where device_hash=? and member_id='matteo-galli' and youtube_since<?
                  and 'NEW_YOUTUBE_VIDEO'=any(string_to_array(topics,','))
                """,title,"youtube:"+video.id(),target.hash(),OffsetDateTime.ofInstant(video.published(),ZoneOffset.UTC));
            if(ready!=1)return false;
            var uri=endpoint(crypto.decrypt(target.encrypted()));
            int code=Client.HTTP.send(pushRequest(uri,signingKey(),now),HttpResponse.BodyHandlers.discarding()).statusCode();
            if(code>=200&&code<300) {
                db.update("update gh_push_youtube_sent set sent_at=now() where device_hash=? and video_id=?",target.hash(),video.id());
                LoggerFactory.getLogger(HubPush.class).info("hub_youtube_push accepted video={}",video.id());
            }else if(code==404||code==410) {
                db.update("delete from gh_push_device where device_hash=? and member_id='matteo-galli'",target.hash());
            }else LoggerFactory.getLogger(HubPush.class).warn("hub_youtube_push status={}",code);
            return true; // one push per device per tick, do not overwrite the notice immediately
        }
        return false;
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
            update gh_push_device set last_event=?, last_title=?, last_notice_id=?,last_sent=now()
            where device_hash=? and member_id=? and topics=? and last_event is not distinct from ?
            """,event,title,event,target.hash(),target.member(),target.topics(),target.last());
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
        db.update("update gh_push_device set last_event=?,last_title=null,last_notice_id=null where device_hash=? and last_event=?",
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
