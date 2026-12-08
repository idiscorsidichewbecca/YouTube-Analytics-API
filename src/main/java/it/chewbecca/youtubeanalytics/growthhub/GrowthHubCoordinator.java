package it.chewbecca.youtubeanalytics.growthhub;

import it.chewbecca.youtubeanalytics.community.CommunityManager;
import it.chewbecca.youtubeanalytics.client.GoogleApiException;
import it.chewbecca.youtubeanalytics.client.YouTubeStudioClient;
import it.chewbecca.youtubeanalytics.exception.YoutubeNotConnectedException;
import it.chewbecca.youtubeanalytics.performance.PerformanceAdvisor;
import it.chewbecca.youtubeanalytics.performance.VideoOptimizationService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.concurrent.*;

import static org.springframework.http.HttpStatus.*;
import static it.chewbecca.youtubeanalytics.growthhub.GrowthHubStore.*;

@Service
@ConditionalOnProperty(name="app.growth-hub.enabled",havingValue="true")
public class GrowthHubCoordinator {
    private static final Logger log=LoggerFactory.getLogger(GrowthHubCoordinator.class);
    private static final ZoneId ROME=ZoneId.of("Europe/Rome");
    private final GrowthHubStore store;
    private final GrowthHubReportBuilder reports;
    private final PerformanceAdvisor advisor;
    private final VideoOptimizationService edits;
    private final CommunityManager community;
    private final GrowthHubMemoryGuard memory;
    private final Clock clock;
    private final boolean dryRun;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon(true).name("growth-hub-worker").factory());
    private volatile Schedule config;
    private LocalDate lastAttemptedWeek;
    private LocalDate lastMaintenance;
    private Instant refreshedQueue=Instant.EPOCH;
    private OffsetDateTime nextDue;

    public GrowthHubCoordinator(GrowthHubStore store,GrowthHubReportBuilder reports,PerformanceAdvisor advisor,
                                VideoOptimizationService edits,CommunityManager community,GrowthHubMemoryGuard memory,
                                Clock clock,@Value("${app.growth-hub.dry-run:true}") boolean dryRun) {
        this.store=store;this.reports=reports;this.advisor=advisor;this.edits=edits;
        this.community=community;this.memory=memory;this.clock=clock;this.dryRun=dryRun;
    }

    @PostConstruct void start() { worker.scheduleWithFixedDelay(this::safeTick,10,60,TimeUnit.SECONDS); }
    @PreDestroy void stop() { worker.shutdownNow(); }

    public Schedule schedule() { return store.schedule(); }
    public Schedule updateSchedule(Schedule next) { var saved=store.updateSchedule(next);config=saved;return saved; }
    public Map<String,Object> status() {
        return Map.of("schedule",store.schedule(),"timezone","Europe/Rome","weeks",store.weeks(),
                "dryRun",dryRun,"workerCount",1,"chunkSize",5,
                "note","L'orario configurato vale per i prossimi report; le scadenze già salvate sono immutabili.");
    }

    static LocalDate weekKey(LocalDate date) { return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); }
    static OffsetDateTime scheduledAt(LocalDate key,Schedule s) {
        return key.plusDays(s.day()-1L).atTime(s.reportTime()).atZone(ROME).toOffsetDateTime();
    }
    static OffsetDateTime executionAt(LocalDate key,Schedule s) {
        return key.plusDays(s.day()-1L).with(TemporalAdjusters.next(DayOfWeek.MONDAY)).atTime(s.executionTime()).atZone(ROME).toOffsetDateTime();
    }

    static OffsetDateTime nextExecution(OffsetDateTime after,Schedule s) {
        var local=after.atZoneSameInstant(ROME);
        var key=weekKey(local.toLocalDate()).minusWeeks(1);
        for(int i=0;i<4;i++) {
            var slot=executionAt(key.plusWeeks(i),s);
            if(slot.isAfter(after))return slot;
        }
        throw new IllegalStateException("Prossima esecuzione non calcolabile");
    }

    private void safeTick() {
        try { tick(); }
        catch(RuntimeException e) { log.warn("growth_hub_tick outcome=ERROR exception={}",e.getClass().getSimpleName()); }
    }
    void tick() {
        var now=clock.instant().atZone(ROME);
        if(config==null)config=store.schedule();
        if(!now.toLocalDate().equals(lastMaintenance)) {
            store.maintenance();lastMaintenance=now.toLocalDate();
        }
        if(Duration.between(refreshedQueue,clock.instant()).compareTo(Duration.ofHours(1))>=0) {
            store.recoverExecution();nextDue=store.nextDue();refreshedQueue=clock.instant();
        }
        if(store.consumeQueueChange())nextDue=store.nextDue();
        // A disabled admin schedule pauses both collection and execution; no action bypasses this setting.
        var s=config;
        if(!s.enabled()||!memory.available())return;
        var key=weekKey(now.toLocalDate());
        var scheduled=scheduledAt(key,s);
        var execute=executionAt(key,s);
        if(now.toLocalDate().equals(scheduled.toLocalDate())&&!now.toInstant().isBefore(scheduled.toInstant())
                &&now.toInstant().isBefore(execute.toInstant())&&!key.equals(lastAttemptedWeek)) {
            var maybe=store.startWeek(key,scheduled,execute,advisor.channel());
            lastAttemptedWeek=key;
            if(maybe.isPresent()) {
                var week=maybe.get();
                try { store.finishWeek(week.id(),reports.generate(week)); }
                catch(RuntimeException e) {
                    store.finishWeek(week.id(),"FAILED");
                    log.warn("growth_hub_generate outcome=FAILED exception={}",e.getClass().getSimpleName());
                }
            }
            nextDue=store.nextDue();
        }
        if(nextDue==null||clock.instant().isBefore(nextDue.toInstant()))return;
        // The worker never overlaps itself. No image, MP4 or unbounded task payload is read here.
        for(int i=0;i<5;i++) {
            if(!config.enabled()||!memory.available())return;
            var next=store.claimNext();
            if(next.isEmpty()) {nextDue=store.nextDue();return;}
            execute(next.get());
        }
        nextDue=store.nextDue();
    }

    private Week openWeek(String id) {
        var w=store.week(id);
        if(!List.of("READY","PARTIAL").contains(w.status())||!clock.instant().isBefore(w.executeAt().toInstant()))
            throw new ResponseStatusException(CONFLICT,"Settimana non aperta per nuove proposte");
        if(!w.channelId().equals(advisor.channel()))
            throw new ResponseStatusException(CONFLICT,"Canale cambiato");
        return w;
    }

    static boolean supportsAction(String member,String kind) {
        if(member==null||kind==null)return false;
        if("COMMENT_REPLY".equals(kind))return "matteo-galli".equals(member);
        return Set.of("simone","matteo-galli","matteo-segalla","nicola").contains(member)
                &&Set.of("VIDEO_TITLE","VIDEO_DESCRIPTION").contains(kind);
    }

    public Task stageVideo(String weekId,String videoId,String action,String reason,List<String> options,String choice) {
        return stageVideo(weekId,"nicola",videoId,action,reason,options,choice);
    }

    public Task stageVideo(String weekId,String member,String videoId,String action,String reason,List<String> options,String choice) {
        var w=openWeek(weekId);
        if(!supportsAction(member,"VIDEO_"+action))throw new ResponseStatusException(BAD_REQUEST,"Modifica non supportata per questo profilo");
        if(!List.of("TITLE","DESCRIPTION").contains(action))throw new IllegalArgumentException("Solo titoli e descrizioni; copertine manuali");
        int selected=List.of("A","B","C").indexOf(choice);
        if(selected<0||selected>=options.size())throw new IllegalArgumentException("Seleziona un'alternativa esatta");
        if(edits.hubCooldown(videoId))throw new ResponseStatusException(CONFLICT,"Attendi 14 giorni dall’ultima modifica effettivamente applicata al video");
        store.assertCanStage(w,member,"video:"+videoId);
        var draft=edits.prepare(videoId,action,reason,options,List.of());
        String proposed=draft.options().get(selected);
        var input=new TaskInput("VIDEO_"+action,videoId,"video:"+videoId,
                action.equals("TITLE")?"Aggiorna il titolo":"Aggiorna la descrizione",reason,
                draft.previous(),proposed,draft.id(),draft.revision(),choice);
        return store.stage(w,member,input);
    }

    public Task stageComment(String weekId,String threadId,String commentId,String reply,String reason) {
        var w=openWeek(weekId);
        store.assertCanStage(w,"matteo-galli","comment:"+threadId);
        var batch=community.prepare(List.of(new CommunityManager.Proposal(threadId,commentId,reply,"MEDIUM",reason)));
        var item=batch.items().getFirst();
        if(!"DRAFT".equals(item.status()))throw new IllegalArgumentException("Commento da gestire manualmente");
        var input=new TaskInput("COMMENT_REPLY",threadId,"comment:"+threadId,"Rispondi a un commento",
                reason,item.original(),item.reply(),batch.id(),batch.revision(),null);
        return store.stage(w,"matteo-galli",input);
    }

    private void execute(Task t) {
        String state="UNKNOWN",code="UNCONFIRMED";
        try {
            var w=store.week(t.weekId());
            if(!w.channelId().equals(advisor.channel())) {
                state="STALE";code="CHANNEL_CHANGED";
            } else if(supportsAction(t.memberId(),t.kind())&&List.of("VIDEO_TITLE","VIDEO_DESCRIPTION").contains(t.kind())) {
                var draft=edits.preview(t.sourceId());
                if(!t.targetId().equals(draft.videoId())||!t.kind().equals("VIDEO_"+draft.action())
                        ||!Objects.equals(t.beforeText(),draft.previous())||draft.revision()!=t.sourceRevision()) {
                    state="STALE";code="DRAFT_CHANGED";
                }else {
                    var r=edits.applyDashboardApproved(t.sourceId(),t.sourceRevision(),t.sourceChoice(),t.afterText(),dryRun);
                    code=r.status();state=switch(code) {
                        case "APPLIED","ALREADY_APPLIED","RECONCILED" -> "APPLIED";
                        case "WOULD_APPLY","WOULD_RECONCILE" -> "DRY_RUN";
                        case "STALE","COOLDOWN","OTHER_CHANGE_PENDING" -> "STALE";
                        case "UNKNOWN_REQUIRES_REVIEW" -> "UNKNOWN";
                        default -> "FAILED";
                    };
                }
            } else if(supportsAction(t.memberId(),t.kind())&&t.kind().equals("COMMENT_REPLY")) {
                var draft=community.preview(t.sourceId());
                if(draft.revision()!=t.sourceRevision()||draft.items().size()!=1
                        ||!Objects.equals(draft.items().getFirst().original(),t.beforeText())
                        ||!Objects.equals(draft.items().getFirst().threadId(),t.targetId())) {
                    state="STALE";code="DRAFT_CHANGED";
                }else {
                    var r=community.publishDashboardApproved(t.sourceId(),t.sourceRevision(),t.afterText(),dryRun);
                    code=r.outcomes().isEmpty()?"NO_OUTCOME":r.outcomes().getFirst().status();
                    state=switch(code) {
                        case "PUBLISHED" -> "APPLIED";
                        case "WOULD_PUBLISH" -> "DRY_RUN";
                        case "UNREPLYABLE","ALREADY_REPLIED","OTHER_BATCH_PENDING" -> "STALE";
                        case "UNKNOWN","NO_OUTCOME" -> "UNKNOWN";
                        default -> "FAILED";
                    };
                }
            }else {state="STALE";code="UNSUPPORTED_ACTION";}
        }catch(RuntimeException e) {
            // Conservative: the downstream call may have reached YouTube. Human review, never automatic retry.
            log.warn("growth_hub_execute task={} exception={}",t.id(),e.getClass().getSimpleName());
            if(e instanceof YoutubeNotConnectedException) {
                state="FAILED";code="NOT_CONNECTED";
            } else if(e instanceof GoogleApiException google && YouTubeStudioClient.quota(google)) {
                state="FAILED";code="QUOTA";
            } else if(e instanceof GoogleApiException google && (google.getStatusCode()==401||google.getStatusCode()==403)) {
                state="FAILED";code="AUTHORIZATION";
            } else if(e instanceof GoogleApiException google && google.getStatusCode()==404) {
                state="FAILED";code="NOT_FOUND";
            } else {
                state="UNKNOWN";code="MANUAL_REVIEW_REQUIRED";
            }
        }
        store.finishTask(t,state,code);
    }
}
