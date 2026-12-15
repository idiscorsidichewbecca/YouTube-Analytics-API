package it.chewbecca.youtubeanalytics.growthhub;

import it.chewbecca.youtubeanalytics.community.CommunityManager;
import it.chewbecca.youtubeanalytics.client.GoogleApiException;
import it.chewbecca.youtubeanalytics.client.YouTubeStudioClient;
import it.chewbecca.youtubeanalytics.exception.YoutubeNotConnectedException;
import it.chewbecca.youtubeanalytics.performance.PerformanceAdvisor;
import it.chewbecca.youtubeanalytics.performance.VideoOptimizationService;
import it.chewbecca.youtubeanalytics.performance.ChannelGrowthService;
import it.chewbecca.youtubeanalytics.performance.GrowthChannelChanges;
import it.chewbecca.youtubeanalytics.performance.TimedCaptionGrowthService;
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
    private final GrowthChannelChanges changes;
    private final TimedCaptionGrowthService captions;
    private final ChannelGrowthService growth;
    @org.springframework.beans.factory.annotation.Autowired
    private StudioPerformance performance;
    private final GrowthHubMemoryGuard memory;
    private final GrowthHubChannelScore channelScore;
    private final GrowthHubInstagram instagram;
    private final GrowthHubApiBudget budget;
    private Instant nextScoreCheck=Instant.EPOCH;
    private final Clock clock;
    private final boolean dryRun;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon(true).name("growth-hub-worker").factory());
    private LocalDate lastAttemptedWeek;
    private OffsetDateTime reportRetryAt;
    private LocalDate lastMaintenance;
    private Instant refreshedQueue=Instant.EPOCH;
    private OffsetDateTime nextDue;

    public GrowthHubCoordinator(GrowthHubStore store,GrowthHubReportBuilder reports,PerformanceAdvisor advisor,
                                VideoOptimizationService edits,CommunityManager community,GrowthHubMemoryGuard memory,
                                Clock clock,@Value("${app.growth-hub.dry-run:true}") boolean dryRun,
                                GrowthChannelChanges changes,TimedCaptionGrowthService captions,ChannelGrowthService growth,GrowthHubChannelScore channelScore,GrowthHubInstagram instagram,GrowthHubApiBudget budget) {
        this.store=store;this.reports=reports;this.advisor=advisor;this.edits=edits;
        this.community=community;this.memory=memory;this.clock=clock;this.dryRun=dryRun;this.changes=changes;this.captions=captions;this.growth=growth;this.channelScore=channelScore;this.instagram=instagram;this.budget=budget;
    }

    @PostConstruct void start() { worker.scheduleWithFixedDelay(this::safeTick,10,60,TimeUnit.SECONDS); }
    @PreDestroy void stop() { worker.shutdownNow(); }

    // Manual runs share the native report worker. External jobs are leased to a connected
    // ChatGPT runner; the backend must not pretend to invoke a ChatGPT scheduled task.
    private static final List<String> TEST_JOBS=List.of("REPORT","RECENT","MID","HISTORICAL","THUMBNAILS","RESULTS");
    public record TestStep(String job,String state,String detail,Instant startedAt,Instant finishedAt) {}
    public record TestRun(String id,String weekId,List<TestStep> steps,Instant createdAt) {}
    private String testId,testWeek;
    private Instant testCreated;
    private final List<TestStep> testSteps=new ArrayList<>();
    private boolean testActive() {
        return testSteps.stream().anyMatch(s->Set.of("QUEUED","WAITING_RUNNER","RUNNING").contains(s.state()));
    }
    public synchronized TestRun testStatus() {
        expireTestLease();
        return new TestRun(testId,testWeek,List.copyOf(testSteps),testCreated);
    }
    public synchronized TestRun cancelTest(String runId) {
        expireTestLease();
        if(!Objects.equals(testId,runId)||!testActive())
            throw new ResponseStatusException(CONFLICT,"Test non corrente");
        // Never interrupt a running report or a leased runner: its side effects may be uncertain.
        if(testSteps.stream().anyMatch(s->"RUNNING".equals(s.state()))||
                (testSteps.size()>0&&"QUEUED".equals(testSteps.getFirst().state())))
            throw new ResponseStatusException(CONFLICT,"Test in esecuzione: attendi la conclusione");
        for(int i=0;i<testSteps.size();i++) {
            if(Set.of("QUEUED","WAITING_RUNNER").contains(testSteps.get(i).state()))
                setTestStep(i,"CANCELLED","Annullato dall'amministratore");
        }
        return testStatus();
    }
    public synchronized TestRun requestTest(String job) {
        expireTestLease();
        if(testActive())throw new ResponseStatusException(CONFLICT,"Test già in corso");
        if(!"ALL".equals(job)&&!TEST_JOBS.contains(job))throw new ResponseStatusException(BAD_REQUEST,"Automazione sconosciuta");
        if(!store.schedulingAllowed())throw new ResponseStatusException(CONFLICT,"SCHEDULING_DISABLED: schedulazioni bloccate");
        if(!memory.lightAvailable())throw new ResponseStatusException(CONFLICT,"MEMORY_PRESSURE: memoria insufficiente per accodare il test");
        testId=UUID.randomUUID().toString();testWeek=null;testCreated=clock.instant();testSteps.clear();
        // Every external job requires an open week; report preparation is the prerequisite.
        var jobs="ALL".equals(job)?TEST_JOBS:"REPORT".equals(job)?List.of(job):List.of("REPORT",job);
        for(String name:jobs)testSteps.add(new TestStep(name,"QUEUED","",null,null));
        worker.execute(this::prepareTest);
        return testStatus();
    }
    private synchronized void setTestStep(int index,String state,String detail) {
        var old=testSteps.get(index);var now=clock.instant();
        testSteps.set(index,new TestStep(old.job(),state,detail,
                "RUNNING".equals(state)?now:old.startedAt(),
                Set.of("SUCCEEDED","FAILED","BLOCKED","REUSED","EXPIRED","CANCELLED").contains(state)?now:null));
    }
    private void prepareTest() {
        synchronized(this) {setTestStep(0,"RUNNING","Verifica settimana e report");}
        try {
            var key=weekKey(clock.instant().atZone(ROME).toLocalDate());
            store.repairOpenWeekCalendar(key);
            var open=store.openDiscoveryWeek(key);
            boolean reused=open.isPresent();
            if(open.isEmpty()) {
                if(!memory.available())throw new IllegalStateException("MEMORY_PRESSURE: risorse insufficienti per generare il report");
                var s=store.schedule();
                if(!clock.instant().isBefore(executionAt(key,s).toInstant()))
                    throw new IllegalStateException("Finestra settimanale chiusa");
                collectReport(key,s);
                open=store.openDiscoveryWeek(key);
            }
            var week=open.orElseThrow(()->new IllegalStateException("Report non disponibile"));
            if(week.thumbnailExecuteAt()==null||week.thumbnailExpiryAt()==null)
                throw new IllegalStateException("Calendario copertine non disponibile");
            synchronized(this) {
                testWeek=week.id();
                setTestStep(0,reused?"REUSED":"SUCCEEDED",reused?"Report esistente: "+week.status():"Report generato: "+week.status());
                advanceTest();
            }
        } catch(RuntimeException e) {
            synchronized(this) {
                setTestStep(0,"FAILED",e instanceof IllegalStateException&&e.getMessage()!=null&&e.getMessage().startsWith("MEMORY_PRESSURE:")?e.getMessage():"Report o settimana non disponibile: "+e.getClass().getSimpleName());
                for(int i=1;i<testSteps.size();i++)setTestStep(i,"BLOCKED","Prerequisito settimana/report non disponibile");
            }
        }
    }
    private void advanceTest() {
        for(int i=1;i<testSteps.size();i++) {
            if(!"QUEUED".equals(testSteps.get(i).state()))continue;
            // The scans use disjoint time bands; serialize access without treating a
            // failed independent scan as a failed prerequisite of the next one.
            setTestStep(i,"WAITING_RUNNER","In attesa del runner ChatGPT connesso");return;
        }
    }
    private void expireTestLease() {
        for(int i=1;i<testSteps.size();i++) {
            var step=testSteps.get(i);
            boolean expired="RUNNING".equals(step.state())&&step.startedAt().plus(Duration.ofHours(2)).isBefore(clock.instant())
                    ||"WAITING_RUNNER".equals(step.state())&&testCreated.plus(Duration.ofHours(12)).isBefore(clock.instant());
            if(expired) {setTestStep(i,"EXPIRED","Runner non confermato; nessun retry automatico");advanceTest();}
        }
    }
    public synchronized Map<String,Object> claimTest(String job) {
        expireTestLease();
        for(int i=1;i<testSteps.size();i++) {
            var step=testSteps.get(i);
            if(!step.job().equals(job)||!"WAITING_RUNNER".equals(step.state()))continue;
            if(!store.schedulingAllowed())throw new ResponseStatusException(CONFLICT,"SCHEDULING_DISABLED: schedulazioni bloccate");
            // Thumbnail decoding needs more headroom than editorial API reads.
            if(!("THUMBNAILS".equals(job)?memory.available():memory.lightAvailable()))
                throw new ResponseStatusException(CONFLICT,"MEMORY_PRESSURE: risorse insufficienti per "+job);
            var week=store.week(testWeek);
            if(!List.of("READY","PARTIAL").contains(week.status())||!clock.instant().isBefore(week.executeAt().toInstant())) {
                setTestStep(i,"BLOCKED","Settimana non più aperta");advanceTest();return Map.of("claimed",false);
            }
            setTestStep(i,"RUNNING","Runner connesso");
            return Map.of("claimed",true,"runId",testId,"weekId",testWeek,"job",job);
        }
        return Map.of("claimed",false);
    }
    public synchronized TestRun finishTest(String runId,String job,boolean success,String detail) {
        expireTestLease();
        if(!Objects.equals(testId,runId))throw new ResponseStatusException(CONFLICT,"Test non corrente");
        if(detail==null||detail.isBlank()||detail.length()>500)throw new ResponseStatusException(BAD_REQUEST,"Esito richiesto (max 500 caratteri)");
        for(int i=1;i<testSteps.size();i++) {
            var step=testSteps.get(i);
            if(step.job().equals(job)&&"RUNNING".equals(step.state())) {
                setTestStep(i,success?"SUCCEEDED":"FAILED",detail);advanceTest();return testStatus();
            }
        }
        throw new ResponseStatusException(CONFLICT,"Step non in esecuzione");
    }

    public Schedule schedule() { return store.schedule(); }
    public Map<String,Object> resumeAutomation() {
        store.resumeAutomation();
        return status();
    }
    public Schedule updateSchedule(Schedule next) { return store.updateSchedule(next); }
    public Map<String,Object> adminStatus() {
        var result = status();
        result.put("performance", performance.status());
        return result;
    }

    public Map<String,Object> status() {
        var schedule = store.schedule();
        var health = store.automationHealth();
        var result=new LinkedHashMap<String,Object>();
        result.put("schedule",schedule);result.put("timezone","Europe/Rome");result.put("weeks",store.weeks());
        result.put("dryRun",dryRun);result.put("workerCount",1);result.put("chunkSize",5);
        result.put("automationHealth",health);result.put("apiBudget",budget.snapshot());result.put("memory",memory.snapshot());
        result.put("testRun",testStatus());
        result.put("schedulingAllowed",schedule.enabled()&&health.stream().noneMatch(job->job.blockedAt()!=null));
        result.put("note","Editoriale: "+DayOfWeek.of(schedule.executionDay())+" "+schedule.executionTime()+", scadenza "+DayOfWeek.of(schedule.editorialExpiryDay())+" "+schedule.editorialExpiryTime()+". Copertine: "+DayOfWeek.of(schedule.thumbnailDay())+" "+schedule.thumbnailTime()+", scadenza "+DayOfWeek.of(schedule.thumbnailExpiryDay())+" "+schedule.thumbnailExpiryTime()+" (Europe/Rome).");
        return result;
    }

    static LocalDate weekKey(LocalDate date) { return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); }
    static OffsetDateTime scheduledAt(LocalDate key,Schedule s) {
        return key.plusDays(s.day()-1L).atTime(s.reportTime()).atZone(ROME).toOffsetDateTime();
    }
    static OffsetDateTime executionAt(LocalDate key,Schedule s) {
        return key.plusDays(s.executionDay()-1L).atTime(s.executionTime()).atZone(ROME).toOffsetDateTime();
    }

    static OffsetDateTime approvalExpiry(OffsetDateTime execution) {
        return execution.atZoneSameInstant(ROME).toLocalDate()
                .with(TemporalAdjusters.next(DayOfWeek.MONDAY)).atTime(9,0).atZone(ROME).toOffsetDateTime();
    }

    static OffsetDateTime followingSlot(OffsetDateTime due,int isoDay,LocalTime time) {
        return due.atZoneSameInstant(ROME).toLocalDate()
                .with(TemporalAdjusters.next(DayOfWeek.of(isoDay))).atTime(time).atZone(ROME).toOffsetDateTime();
    }

    static boolean validSchedule(Schedule s) {
        for(int day:new int[]{s.executionDay(),s.editorialExpiryDay(),s.thumbnailDay(),s.thumbnailExpiryDay()})
            if(day<1||day>7)return false;
        for(var time:List.of(s.editorialExpiryTime(),s.thumbnailTime(),s.thumbnailExpiryTime()))
            if(time.getSecond()!=0||time.getNano()!=0)return false;
        if(s.executionDay().equals(s.thumbnailDay())||s.executionDay().equals(s.editorialExpiryDay())||s.thumbnailDay().equals(s.thumbnailExpiryDay()))return false;
        var key=LocalDate.of(2026,1,5);
        var due=executionAt(key,s);
        return scheduledAt(key,s).isBefore(due);
    }

    static boolean thumbnail(String kind) { return "VIDEO_THUMBNAIL".equals(kind); }

    static OffsetDateTime taskExecutionAt(Week week,String kind) {
        return thumbnail(kind)&&week.thumbnailExecuteAt()!=null ? week.thumbnailExecuteAt() : thumbnail(kind)
                ? week.executeAt().atZoneSameInstant(ROME).toLocalDate()
                    .with(TemporalAdjusters.next(DayOfWeek.MONDAY)).atTime(12,0).atZone(ROME).toOffsetDateTime()
                : week.executeAt();
    }

    static OffsetDateTime taskApprovalExpiry(Week week,String kind) {
        var due=taskExecutionAt(week,kind);
        if(!thumbnail(kind))return week.editorialExpiryAt()!=null?week.editorialExpiryAt():approvalExpiry(due);
        if(week.thumbnailExpiryAt()!=null)return week.thumbnailExpiryAt();
        return due.atZoneSameInstant(ROME).toLocalDate().plusDays(1)
                .atTime(9,0).atZone(ROME).toOffsetDateTime();
    }

    /** Quota retries stay in the original lane; never consume the other lane's day. */
    static OffsetDateTime nextLaneRetry(OffsetDateTime originalDue,OffsetDateTime earliest,String kind) {
        var base=originalDue.atZoneSameInstant(ROME);
        var candidate=earliest.atZoneSameInstant(ROME);
        var day=base.getDayOfWeek();
        var date=candidate.toLocalDate().with(TemporalAdjusters.nextOrSame(day));
        var slot=date.atTime(base.toLocalTime()).atZone(ROME);
        if(date.equals(candidate.toLocalDate())&&slot.isBefore(candidate))slot=candidate;
        if(slot.isBefore(base))slot=base;
        return slot.toOffsetDateTime();
    }

    private void safeTick() {
        try { tick(); }
        catch(RuntimeException e) { log.warn("growth_hub_tick outcome=ERROR exception={}",e.getClass().getSimpleName()); }
    }
    void tick() {
        var now=clock.instant().atZone(ROME);
        if(!now.toLocalDate().equals(lastMaintenance)) {
            store.maintenance();lastMaintenance=now.toLocalDate();
        }
        boolean hourly = Duration.between(refreshedQueue, clock.instant()).compareTo(Duration.ofHours(1)) >= 0;
        if (hourly) {
            store.recoverExecution();
            store.recoverDiscovery();
            store.observeCompletedBatches();
        }
        boolean changed = store.consumeQueueChange();
        if (hourly || changed) nextDue = store.nextDue();
        var state = store.tickState();
        var s = state.schedule();
        if (state.expired()) store.expirePendingProposals();
        if (hourly) {
            store.repairOpenWeekCalendar(weekKey(now.toLocalDate()), s);
            refreshedQueue = clock.instant();
        }
        if (!s.enabled() || state.blocked() || !memory.available()) return;
        if (!clock.instant().isBefore(nextScoreCheck)) {
            nextScoreCheck = clock.instant().plus(Duration.ofHours(6));
            try { performance.measure("Controllo voto canale", () -> { channelScore.refreshIfNeeded(); return null; }); }
            catch (RuntimeException e) { log.warn("growth_hub_score unavailable exception={}", e.getClass().getSimpleName()); }
        }
        var key = openReportSlot(now, s);
        if (key.isPresent() && !key.get().equals(lastAttemptedWeek)
                && (reportRetryAt == null || !now.toOffsetDateTime().isBefore(reportRetryAt))) {
            collectReport(key.get(), s);
        }
        if (nextDue != null && !clock.instant().isBefore(nextDue.toInstant())) {
            // Approved work uses the reserve before the next editorial scan.
            for (int i = 0; i < 5 && memory.available(); i++) {
                var next = store.claimNext();
                if (next.isEmpty()) break;
                performance.measure("Ultima modifica approvata", () -> {
                    budget.withinApprovedExecution(() -> execute(next.get()));
                    return null;
                });
                store.observeCompletedBatches();
            }
            nextDue = store.nextDue();
        }
    }

    static Optional<LocalDate> openReportSlot(ZonedDateTime time, Schedule schedule) {
        var now = time.withZoneSameInstant(ROME).toOffsetDateTime();
        var key = weekKey(now.toLocalDate());
        if (now.isBefore(scheduledAt(key, schedule))) key = key.minusWeeks(1);
        return now.isBefore(executionAt(key, schedule)) ? Optional.of(key) : Optional.empty();
    }

    private void collectReport(LocalDate key, Schedule schedule) {
        var slot = scheduledAt(key, schedule);
        lastAttemptedWeek = key;
        reportRetryAt = null;
        final String channel;
        try {
            channel = advisor.channel();
        } catch (YoutubeNotConnectedException error) {
            store.recordAutomationRun("REPORT", slot, "FAILED", "NOT_CONNECTED");
            return;
        }
        var week = store.startWeek(key, slot, executionAt(key, schedule), channel);
        if (week.isEmpty()) {
            store.reportRetryAt(key).ifPresent(retry -> {
                if (retry.toInstant().isAfter(clock.instant()) && retry.isBefore(executionAt(key, schedule))) {
                    reportRetryAt = retry;
                    lastAttemptedWeek = null;
                }
            });
            return;
        }
        var opened = week.get();
        try {
            String status = performance.measure("Report settimanale", () -> reports.generate(opened));
            store.finishWeek(opened, status, "READY".equals(status) ? null : "PARTIAL".equals(status) ? "PARTIAL_SOURCES" : "REPORT_UNAVAILABLE");
        } catch (GrowthHubApiBudget.Deferred deferred) {
            store.recordDeferredReport(opened.id(), slot, deferred.retryAt());
            if (deferred.retryAt().isBefore(opened.executeAt())) {
                reportRetryAt = deferred.retryAt();
                lastAttemptedWeek = null;
            }
        } catch (RuntimeException error) {
            store.finishWeek(opened, "FAILED", "REPORT_UNAVAILABLE");
            log.warn("growth_hub_generate outcome=FAILED exception={}", error.getClass().getSimpleName());
        }
        nextDue = store.nextDue();
    }

    private Week openWeek(String id) {
        if (store.automationHealth().stream().anyMatch(job -> job.blockedAt() != null))
            throw new ResponseStatusException(CONFLICT,"Automazioni bloccate. Verifica il pannello Admin.");
        var w=store.week(id);
        if(!List.of("READY","PARTIAL").contains(w.status())||!clock.instant().isBefore(w.executeAt().toInstant()))
            throw new ResponseStatusException(CONFLICT,"Settimana non aperta per nuove proposte");
        if(!w.channelId().equals(advisor.channel()))
            throw new ResponseStatusException(CONFLICT,"Canale cambiato");
        return w;
    }

    static boolean supportsAction(String member,String kind) {
        if(member==null||kind==null)return false;
        if("IG_CAPTION_EDIT".equals(kind))return "simone".equals(member);
        if(Set.of("IG_COMMENT_REPLY","IG_COMMENT_HIDE").contains(kind))return "matteo-galli".equals(member);
        if("VIDEO_THUMBNAIL".equals(kind))return "filippo".equals(member);
        if(Set.of("COMMENT_REPLY","PLAYLIST_CREATE","PLAYLIST_ADD","PLAYLIST_MOVE","LOCALIZATION_ADD","CAPTION_ADD").contains(kind))return "matteo-galli".equals(member);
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
        Instant publishAt="TITLE".equals(action)?advisor.ownedScheduledPublication(videoId):null;
        if(publishAt!=null&&!publishAt.isAfter(w.executeAt().toInstant()))
            throw new ResponseStatusException(CONFLICT,"Il video esce prima del batch domenicale");
        var input=new TaskInput("VIDEO_"+action,videoId,"video:"+videoId,
                action.equals("TITLE")?"Aggiorna il titolo":"Aggiorna la descrizione",reason,
                draft.previous(),proposed,draft.id(),draft.revision(),choice);
        return store.stage(w,member,input,publishAt==null?null:Map.of("publishBefore",publishAt.toString()));
    }

    public void requireThumbnailCapacity() {
        if(!memory.available())throw new ResponseStatusException(CONFLICT,"MEMORY_PRESSURE: risorse insufficienti per elaborare copertine");
    }

    public Task stageThumbnail(String weekId,String videoId,String reason,Map<String,byte[]> images) {
        var w=openWeek(weekId);
        checkVideo(w,"filippo",videoId);
        var draft=edits.prepareHubThumbnail(videoId,reason,images);
        try{
            String hashes=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(draft.thumbnailOptions());
            String title=advisor.ownedTitle(videoId);
            if(title.length()>180)title=title.substring(0,180);
            return store.stageThumbnail(w,new TaskInput("VIDEO_THUMBNAIL",videoId,"video:"+videoId,
                "Copertina: "+title,reason,draft.previous(),hashes,draft.id(),draft.revision(),null),images);
        }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException("Bozza non serializzabile",e);}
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

    public Task stageInstagramComment(String weekId,String media,String comment,String action,String reply,String reason) {
        var w=openWeek(weekId);
        store.assertCanStage(w,"matteo-galli","ig-comment:"+comment);
        var draft=budget.withinMetaCollection(()->instagram.prepare(media,comment,action,reply));
        return store.stage(w,"matteo-galli",instagramInput(draft,reason),draft);
    }
    public Task stageInstagramCaption(String weekId,String job,String caption,String reason) {
        var w=openWeek(weekId);
        store.assertCanStage(w,"simone","ig-caption:"+job);
        var draft=instagram.prepareCaption(job,caption,w.executeAt());
        return store.stage(w,"simone",instagramCaptionInput(draft,reason),draft);
    }
    static TaskInput instagramCaptionInput(GrowthHubInstagram.CaptionDraft d,String reason) {
        return new TaskInput("IG_CAPTION_EDIT",d.jobId(),"ig-caption:"+d.jobId(),"Caption Reel Instagram",reason,d.before(),d.after(),d.id(),1,null);
    }
    static TaskInput instagramInput(GrowthHubInstagram.Draft d,String reason) {
        boolean hide="HIDE".equals(d.action());
        return new TaskInput(hide?"IG_COMMENT_HIDE":"IG_COMMENT_REPLY",d.comment(),"ig-comment:"+d.comment(),
                hide?"Nascondi commento Reel Instagram":"Rispondi a commento Reel Instagram",reason,d.before(),d.after(),d.id(),1,null);
    }

    private void checkVideo(Week w,String member,String id) {
        if(edits.hubCooldown(id))throw new ResponseStatusException(CONFLICT,"Video in osservazione per 14 giorni");
        store.assertCanStage(w,member,"video:"+id);
    }

    public Task stageLinks(String weekId,String id,List<String> related,String reason) {
        var w=openWeek(weekId);checkVideo(w,"nicola",id);
        var draft=(VideoOptimizationService.Preview)growth.prepareLinks(id,related,List.of(),edits);
        return stageDescription(w,"nicola",draft,"Aggiungi collegamenti a video correlati",reason);
    }
    public Task stageChapters(String weekId,String id,List<ChannelGrowthService.Chapter> chapters,String reason) {
        var w=openWeek(weekId);checkVideo(w,"nicola",id);
        var draft=(VideoOptimizationService.Preview)growth.prepareChapters(id,chapters,edits);
        return stageDescription(w,"nicola",draft,"Aggiungi capitoli al video",reason);
    }
    private Task stageDescription(Week w,String member,VideoOptimizationService.Preview p,String title,String reason) {
        return store.stage(w,member,new TaskInput("VIDEO_DESCRIPTION",p.videoId(),"video:"+p.videoId(),title,reason,p.previous(),p.options().getFirst(),p.id(),p.revision(),"A"));
    }

    public Task stagePlaylistCreate(String weekId,String title,String description,String privacy,String reason) {
        var w=openWeek(weekId);
        return stageChange(w,changes.prepareCreate(title,description,privacy),reason);
    }
    public Task stagePlaylistAdd(String weekId,String playlist,String video,String reason) {
        var w=openWeek(weekId);
        return stageChange(w,changes.prepareAdd(playlist,video),reason);
    }
    public Task stagePlaylistMove(String weekId,String playlist,String item,int position,String reason) {
        var w=openWeek(weekId);
        return stageChange(w,changes.prepareMove(playlist,item,position),reason);
    }
    public Task stageLocalization(String weekId,String id,String target,String source,String title,String description,String reason) {
        var w=openWeek(weekId);checkVideo(w,"matteo-galli",id);
        return stageChange(w,changes.prepareLocalization(id,target,source,title,description),reason);
    }
    public Task stageCaption(String weekId,String video,String sourceTrack,String language,String name,String vtt,String reason) {
        var w=openWeek(weekId);checkVideo(w,"matteo-galli",video);
        var p=captions.prepare(video,sourceTrack,language,name,vtt);
        var payload=captions.detachForHub(p.id());
        return store.stage(w,"matteo-galli",captionInput(p,reason),payload);
    }
    private Task stageChange(Week w,GrowthChannelChanges.Preview preview,String reason) {
        var input=changeInput(preview,reason);
        store.assertCanStage(w,"matteo-galli",input.key());
        var payload=changes.detachForHub(preview.id());
        return store.stage(w,"matteo-galli",input,payload);
    }
    private static String val(Map<String,Object> d,String k){return Objects.toString(d.get(k),"");}
    static TaskInput changeInput(GrowthChannelChanges.Preview p,String reason) {
        var d=p.data();
        String target,key,title,before,after;
        switch(p.action()) {
            case "PLAYLIST_CREATE" -> {
                target="channel";key="playlist-create:"+UUID.nameUUIDFromBytes(val(d,"title").strip().toLowerCase(Locale.ROOT).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                title="Crea playlist: "+val(d,"title");before="Playlist non presente";
                after="Titolo: "+val(d,"title")+"\nVisibilità: "+val(d,"privacy")+"\nDescrizione:\n"+val(d,"description");
            }
            case "PLAYLIST_ADD" -> {
                target=val(d,"playlistId");key="playlist:"+target;
                title="Aggiungi video alla playlist";before="Playlist: "+val(d,"playlistTitle")+"\nVideo non presente: "+val(d,"videoTitle");
                after="Playlist: "+val(d,"playlistTitle")+"\nAggiungi: "+val(d,"videoTitle")+"\nhttps://www.youtube.com/watch?v="+val(d,"videoId");
            }
            case "PLAYLIST_MOVE" -> {
                target=val(d,"playlistId");key="playlist:"+target;
                title="Riordina playlist";before="Playlist: "+val(d,"playlistTitle")+"\n"+val(d,"title")+" — posizione "+(Integer.parseInt(val(d,"previousPosition"))+1);
                after="Playlist: "+val(d,"playlistTitle")+"\n"+val(d,"title")+" — posizione "+(Integer.parseInt(val(d,"position"))+1);
            }
            case "LOCALIZATION_ADD" -> {
                target=val(d,"videoId");key="video:"+target;title="Traduci titolo e descrizione ("+val(d,"targetLanguage")+")";
                before="Lingua originale: "+val(d,"sourceLanguage")+"\n"+val(d,"originalTitle")+"\n\n"+val(d,"originalDescription");
                after="Lingua: "+val(d,"targetLanguage")+"\n"+val(d,"title")+"\n\n"+val(d,"description");
            }
            default -> throw new IllegalArgumentException("Azione non supportata");
        }
        if(title.length()>200)title=title.substring(0,200);
        return new TaskInput(p.action(),target,key,title,reason,before,after,p.id(),1,null);
    }
    static TaskInput captionInput(TimedCaptionGrowthService.Preview p,String reason) {
        return new TaskInput("CAPTION_ADD",p.videoId(),"video:"+p.videoId(),"Sottotitoli tradotti ("+p.language()+")",reason,
                "Nuova traccia: "+p.name()+" ("+p.language()+") non presente. Traccia sorgente verificata: "+p.cueCount()+" segmenti.",
                "Lingua: "+p.language()+"\nTraccia: "+p.name()+"\n\n"+p.vtt(),p.id(),1,null);
    }
    private static boolean sameApproval(Task t,TaskInput p) {
        return Objects.equals(t.sourceId(),p.sourceId())&&Objects.equals(t.sourceRevision(),p.sourceRevision())
                &&Objects.equals(t.kind(),p.kind())&&Objects.equals(t.targetId(),p.targetId())
                &&Objects.equals(t.beforeText(),p.beforeText())&&Objects.equals(t.afterText(),p.afterText());
    }
    private void execute(Task t) {
        String state="UNKNOWN",code="UNCONFIRMED",providerId=null;
        try {
            var w=store.week(t.weekId());
            if(!w.channelId().equals(advisor.channel())) {
                state="STALE";code="CHANNEL_CHANGED";
            } else if(supportsAction(t.memberId(),t.kind())&&List.of("VIDEO_TITLE","VIDEO_DESCRIPTION","VIDEO_THUMBNAIL").contains(t.kind())) {
                var draft=edits.preview(t.sourceId());
                Instant deadline="VIDEO_TITLE".equals(t.kind())?store.publicationDeadline(t.id()):null;
                if(deadline!=null&&(!deadline.isAfter(clock.instant())
                        ||!deadline.equals(advisor.ownedScheduledPublication(t.targetId())))) {
                    state="STALE";code="PUBLICATION_CHANGED";
                }else if(!t.targetId().equals(draft.videoId())||!t.kind().equals("VIDEO_"+draft.action())
                        ||!Objects.equals(t.beforeText(),draft.previous())||draft.revision()!=t.sourceRevision()) {
                    state="STALE";code="DRAFT_CHANGED";
                }else {
                    var r="VIDEO_THUMBNAIL".equals(t.kind())
                            ?edits.applyDashboardThumbnail(t.sourceId(),t.sourceRevision(),t.sourceChoice(),t.afterText(),store.executionThumbnail(t),dryRun)
                            :edits.applyDashboardApproved(t.sourceId(),t.sourceRevision(),t.sourceChoice(),t.afterText(),dryRun);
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
                boolean retryAfterQuota = "API_BUDGET".equals(t.resultCode());
                if (!(draft.revision() == t.sourceRevision() || (retryAfterQuota && draft.revision() == t.sourceRevision() + 1))
                        ||draft.items().size()!=1
                        ||!Objects.equals(draft.items().getFirst().original(),t.beforeText())
                        ||!Objects.equals(draft.items().getFirst().threadId(),t.targetId())) {
                    state="STALE";code="DRAFT_CHANGED";
                }else {
                    var r=community.publishDashboardApproved(t.sourceId(),t.sourceRevision(),t.afterText(),dryRun,retryAfterQuota);
                    if (r.quotaReached()) {
                        store.deferTask(t, budget.nextReset());
                        return;
                    }
                    code=r.outcomes().isEmpty()?"NO_OUTCOME":r.outcomes().getFirst().status();
                    state=switch(code) {
                        case "PUBLISHED" -> "APPLIED";
                        case "WOULD_PUBLISH" -> "DRY_RUN";
                        case "UNREPLYABLE","ALREADY_REPLIED","OTHER_BATCH_PENDING" -> "STALE";
                        case "UNKNOWN","NO_OUTCOME" -> "UNKNOWN";
                        default -> "FAILED";
                    };
                }
            }else if(supportsAction(t.memberId(),t.kind())&&"IG_CAPTION_EDIT".equals(t.kind())) {
                var d=store.executionPayload(t,GrowthHubInstagram.CaptionDraft.class);
                if(!sameApproval(t,instagramCaptionInput(d,t.reason()))){state="STALE";code="DRAFT_CHANGED";}
                else {
                    var r=instagram.applyCaption(d,dryRun);code=Objects.toString(r.get("status"),"UNCONFIRMED");
                    providerId=Objects.toString(r.get("providerId"),null);
                    state=switch(code){case "APPLIED" -> "APPLIED";case "DRY_RUN" -> "DRY_RUN";case "STALE" -> "STALE";default -> "UNKNOWN";};
                }
            }else if(supportsAction(t.memberId(),t.kind())&&Set.of("IG_COMMENT_REPLY","IG_COMMENT_HIDE").contains(t.kind())) {
                var d=store.executionPayload(t,GrowthHubInstagram.Draft.class);
                if(!sameApproval(t,instagramInput(d,t.reason()))){state="STALE";code="DRAFT_CHANGED";}
                else {
                    var r=instagram.apply(d,dryRun);code=Objects.toString(r.get("status"),"UNCONFIRMED");
                    providerId=Objects.toString(r.get("providerId"),null);
                    state=switch(code){case "APPLIED" -> "APPLIED";case "DRY_RUN" -> "DRY_RUN";case "STALE" -> "STALE";default -> "UNKNOWN";};
                }
            }else if(supportsAction(t.memberId(),t.kind())&&Set.of("PLAYLIST_CREATE","PLAYLIST_ADD","PLAYLIST_MOVE","LOCALIZATION_ADD","CAPTION_ADD").contains(t.kind())) {
                Object result=null;
                if("CAPTION_ADD".equals(t.kind())) {
                    var d=store.executionPayload(t,TimedCaptionGrowthService.Draft.class);
                    if(!w.channelId().equals(d.owner())||!sameApproval(t,captionInput(d.preview(),t.reason()))) {state="STALE";code="DRAFT_CHANGED";}
                    else if(edits.hubCooldown(t.targetId())){state="STALE";code="COOLDOWN";}
                    else result=captions.applyHub(d,dryRun);
                } else {
                    var d=store.executionPayload(t,GrowthChannelChanges.Draft.class);
                    if(!w.channelId().equals(d.owner())||!sameApproval(t,changeInput(d.preview(),t.reason()))) {state="STALE";code="DRAFT_CHANGED";}
                    else if("LOCALIZATION_ADD".equals(t.kind())&&edits.hubCooldown(t.targetId())){state="STALE";code="COOLDOWN";}
                    else result=changes.applyHub(d,dryRun);
                }
                if(result instanceof Map<?,?> r) {
                    code=Objects.toString(r.get("status"),"UNCONFIRMED");
                    providerId=Objects.toString(r.containsKey("trackId")?r.get("trackId"):r.get("youtubeId"),null);
                    state=switch(code){case "APPLIED","ACCEPTED" -> "APPLIED";case "DRY_RUN" -> "DRY_RUN";default -> "UNKNOWN";};
                }
            }else {state="STALE";code="UNSUPPORTED_ACTION";}
        } catch (GrowthHubApiBudget.Deferred deferred) {
            store.deferTask(t, deferred.retryAt());
            return;
        }catch(RuntimeException|java.io.IOException e) {
            // Conservative: the downstream call may have reached YouTube. Human review, never automatic retry.
            log.warn("growth_hub_execute task={} exception={}",t.id(),e.getClass().getSimpleName());
            if(e instanceof YoutubeNotConnectedException) {
                state="FAILED";code="NOT_CONNECTED";
            } else if(e instanceof GoogleApiException google && YouTubeStudioClient.quota(google)) {
                store.deferTask(t, budget.nextReset());
                return;
            } else if(e instanceof GoogleApiException google && (google.getStatusCode()==401||google.getStatusCode()==403)) {
                state="FAILED";code="AUTHORIZATION";
            } else if(e instanceof GoogleApiException google && google.getStatusCode()==404) {
                state="FAILED";code="NOT_FOUND";
            } else {
                state="UNKNOWN";code="MANUAL_REVIEW_REQUIRED";
            }
        }
        store.finishTask(t,state,code,providerId);
    }
}
