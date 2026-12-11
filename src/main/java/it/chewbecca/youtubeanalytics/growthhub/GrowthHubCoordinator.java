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
    private final GrowthHubMemoryGuard memory;
    private final GrowthHubChannelScore channelScore;
    private final GrowthHubInstagram instagram;
    private final GrowthHubApiBudget budget;
    private Instant nextScoreCheck=Instant.EPOCH;
    private Instant nextDiscoveryCheck=Instant.EPOCH;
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

    public Schedule schedule() { return store.schedule(); }
    public Map<String,Object> resumeAutomation() {
        store.resumeAutomation();
        return status();
    }
    public Schedule updateSchedule(Schedule next) { return store.updateSchedule(next); }
    public Map<String,Object> status() {
        var schedule = store.schedule();
        var health = store.automationHealth();
        return Map.of("schedule",schedule,"timezone","Europe/Rome","weeks",store.weeks(),
                "dryRun",dryRun,"workerCount",1,"chunkSize",5,
                "automationHealth", health, "apiBudget", budget.snapshot(),
                "schedulingAllowed", schedule.enabled() && health.stream().noneMatch(job -> job.blockedAt() != null),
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
        if(!now.toLocalDate().equals(lastMaintenance)) {
            store.maintenance();lastMaintenance=now.toLocalDate();
        }
        if (Duration.between(refreshedQueue, clock.instant()).compareTo(Duration.ofHours(1)) >= 0) {
            store.recoverExecution();
            store.recoverDiscovery();
            store.observeCompletedBatches();
            nextDue = store.nextDue();
            refreshedQueue = clock.instant();
        }
        if (store.consumeQueueChange()) nextDue = store.nextDue();
        var s = store.schedule();
        if (!s.enabled() || !store.schedulingAllowed() || !memory.available()) return;
        if (!clock.instant().isBefore(nextScoreCheck)) {
            nextScoreCheck = clock.instant().plus(Duration.ofHours(6));
            try { channelScore.refreshIfNeeded(); }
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
                budget.withinApprovedExecution(() -> execute(next.get()));
                store.observeCompletedBatches();
            }
            nextDue = store.nextDue();
        }
        if (!clock.instant().isBefore(nextDiscoveryCheck) && memory.available()) {
            nextDiscoveryCheck = clock.instant().plus(Duration.ofMinutes(30));
            store.openDiscoveryWeek(weekKey(now.toLocalDate())).ifPresent(this::discoverRelaunches);
        }
    }

    private void discoverRelaunches(Week week) {
        var claim = store.claimDiscovery();
        if (claim.isEmpty()) return;
        var slot = claim.get();
        try {
            var occupied = store.occupiedVideoSources();
            occupied.addAll(edits.cooling());
            var destinations = new HashSet<String>();
            int staged = 0;
            int attempts = 0;
            for (var candidate : growth.relaunchCandidates(occupied)) {
                if (staged >= 1 || attempts >= 3) break;
                if (occupied.contains(candidate.sourceId()) || occupied.contains(candidate.destinationId())
                        || destinations.contains(candidate.destinationId())) continue;
                attempts++;
                String terms = String.join(", ", candidate.common()).replace("ordine66", "Ordine 66");
                String history = candidate.destinationViews() == null ? "Vista recente dello storico non disponibile."
                        : "Video storico: " + candidate.destinationViews() + " visualizzazioni nella stessa finestra.";
                String reason = "Rilancio del catalogo. Il video recente ha " + candidate.sourceViews()
                        + " visualizzazioni dal " + candidate.from() + " al " + candidate.to()
                        + " e condivide con «" + candidate.destinationTitle() + "» questi temi nel titolo: " + terms + ". "
                        + history + " Il collegamento offre un approfondimento pertinente da verificare prima di approvare.";
                try {
                    stageLinks(week.id(), candidate.sourceId(), List.of(candidate.destinationId()), reason);
                    occupied.add(candidate.sourceId());
                    destinations.add(candidate.destinationId());
                    staged++;
                } catch (ResponseStatusException rejected) {
                    if (rejected.getStatusCode().value() != 409) throw rejected;
                    if (!store.schedulingAllowed()) break;
                } catch (IllegalArgumentException staleCandidate) {
                    log.debug("growth_hub_discovery candidate no longer eligible");
                }
            }
            store.finishDiscovery(slot, "SUCCEEDED", staged == 0 ? "NO_CANDIDATES" : null, slot.plusDays(2));
        } catch (GrowthHubApiBudget.Deferred deferred) {
            store.finishDiscovery(slot, "DEFERRED", "API_BUDGET", deferred.retryAt());
        } catch (GoogleApiException error) {
            boolean quota = YouTubeStudioClient.quota(error);
            store.finishDiscovery(slot, quota ? "DEFERRED" : "FAILED", quota ? "API_BUDGET" : "DISCOVERY_UNAVAILABLE",
                    quota ? budget.nextReset() : slot.plusDays(2));
        } catch (RuntimeException error) {
            store.finishDiscovery(slot, "FAILED", "DISCOVERY_UNAVAILABLE", slot.plusDays(2));
            log.warn("growth_hub_discovery outcome=FAILED exception={}", error.getClass().getSimpleName());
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
            String status = reports.generate(opened);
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
        if(publishAt!=null&&!publishAt.isAfter(clock.instant().plus(Duration.ofMinutes(2))))
            throw new ResponseStatusException(CONFLICT,"Pubblicazione troppo vicina per una nuova approvazione");
        var input=new TaskInput("VIDEO_"+action,videoId,"video:"+videoId,
                action.equals("TITLE")?"Aggiorna il titolo":"Aggiorna la descrizione",reason,
                draft.previous(),proposed,draft.id(),draft.revision(),choice);
        return store.stage(w,member,input,publishAt==null?null:Map.of("publishBefore",publishAt.toString()));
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
