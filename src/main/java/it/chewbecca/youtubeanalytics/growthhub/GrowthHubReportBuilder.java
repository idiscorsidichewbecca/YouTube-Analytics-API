package it.chewbecca.youtubeanalytics.growthhub;

import it.chewbecca.youtubeanalytics.community.CommunityManager;
import it.chewbecca.youtubeanalytics.meta.service.InstagramAnalyticsService;
import it.chewbecca.youtubeanalytics.instagram.InstagramQuizService;
import org.springframework.beans.factory.ObjectProvider;
import it.chewbecca.youtubeanalytics.performance.ChannelGrowthService;
import it.chewbecca.youtubeanalytics.performance.PerformanceAdvisor;
import it.chewbecca.youtubeanalytics.performance.VideoOptimizationService;
import it.chewbecca.youtubeanalytics.publishing.YouTubePublicationCalendar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;
import java.util.function.Supplier;


@Service
@ConditionalOnProperty(name="app.growth-hub.enabled", havingValue="true")
public class GrowthHubReportBuilder {
    private static final Logger log=LoggerFactory.getLogger(GrowthHubReportBuilder.class);
    private final GrowthHubStore store;
    private final PerformanceAdvisor advisor;
    private final ChannelGrowthService growth;
    private final VideoOptimizationService edits;
    private final CommunityManager comments;
    private final InstagramAnalyticsService instagram;
    private final ObjectProvider<InstagramQuizService> stories;
    private final YouTubePublicationCalendar calendar;
    @org.springframework.beans.factory.annotation.Autowired
    private StudioPerformance performance;
    private final GrowthHubMemoryGuard memory;
    private final it.chewbecca.youtubeanalytics.performance.GrowthChannelChanges changes;

    public GrowthHubReportBuilder(GrowthHubStore store,PerformanceAdvisor advisor,ChannelGrowthService growth,
                                  VideoOptimizationService edits,CommunityManager comments,InstagramAnalyticsService instagram,
                                  YouTubePublicationCalendar calendar,GrowthHubMemoryGuard memory,ObjectProvider<InstagramQuizService> stories,it.chewbecca.youtubeanalytics.performance.GrowthChannelChanges changes) {
        this.store=store;this.advisor=advisor;this.growth=growth;this.edits=edits;
        this.comments=comments;this.instagram=instagram;this.calendar=calendar;this.memory=memory;this.stories=stories;this.changes=changes;
    }

    /** One sequential run, six independent reports, one bounded payload per person. */
    public String generate(GrowthHubStore.Week week) {
        LocalDate day=week.scheduledAt().atZoneSameInstant(ZoneId.of("America/Los_Angeles")).toLocalDate().minusDays(3);
        LocalDate from=day.minusDays(27);
        var discovery = once(() -> advisor.editorialDiscovery(day, edits.cooling()));
        var audit = once(() -> advisor.audit("VIDEO", day.minusDays(83), day, 1, 10, edits.cooling()));
        var leaders = once(() -> advisor.leaders(day.minusDays(6), day, 5));
        var statuses = store.reportStatuses(week.id());
        for(var member:store.members()) {
            if (statuses.containsKey(member.id())) continue;
            var evidence=new LinkedHashMap<String,Object>();
            String title,summary;
            try {
                switch(member.id()) {
                    case "simone" -> {
                        title="Produzione e calendario";
                        summary="Organizza le prossime pubblicazioni e usa i contenuti che attirano pubblico come spunto editoriale.";
                        capture(evidence,"editorialDiscovery",discovery);
                        capture(evidence,"leaders",leaders);
                        capture(evidence,"shorts",()->growth.rank("SUBSCRIBERS","SHORT",from,day,5));
                        capture(evidence,"retention",()->{
                            return leaders.get().stream().limit(3).filter(v->"VIDEO".equals(v.video().format())).limit(2).map(v->Map.of("video",v.video(),"retention",growth.retention(v.video().videoId(),from,day))).toList();
                        });
                        capture(evidence,"calendar",()->calendar.between(week.scheduledAt().toInstant(),week.scheduledAt().plusDays(14).toInstant())
                                .stream().filter(YouTubePublicationCalendar.Publication::scheduled)
                                .sorted(java.util.Comparator.comparing(YouTubePublicationCalendar.Publication::publishAt)).limit(40).toList());
                    }
                    case "matteo-galli" -> {
                        title="Performance e crescita";
                        summary="Andamento del canale, contenuti evergreen e commenti YouTube candidati a risposta.";
                        capture(evidence,"channel",()->advisor.channelMetrics(from,day,List.of("CORE","ENGAGEMENT","RATIOS","TRAFFIC")));
                        capture(evidence,"evergreen",()->growth.evergreen("VIDEO",day,10));
                        capture(evidence,"playlists",()->changes.playlists(null));
                        capture(evidence,"subscriberLeaders",()->growth.rank("SUBSCRIBERS","VIDEO",from,day,10));
                        capture(evidence,"editorialDiscovery",discovery);
                        capture(evidence,"videoAudit",audit);
                        capture(evidence,"pendingComments",()->pendingComments(week.scheduledAt().atZoneSameInstant(ZoneId.of("Europe/Rome")).toLocalDate().minusDays(1)));
                    }
                    case "matteo-segalla" -> {
                        title="Ricavi e ottimizzazioni";
                        summary="Esamina ricavi stimati, RPM/CPM e risultati delle modifiche già applicate.";
                        capture(evidence,"editorialDiscovery",discovery);
                        capture(evidence,"revenue",()->growth.rank("REVENUE","ALL",from,day,10));
                        capture(evidence,"rpm",()->growth.rank("RPM","VIDEO",from,day,10));
                        capture(evidence,"historicalRevenue",()->growth.historicalRevenue(day));
                        capture(evidence,"recentOptimizations",()->edits.reviewRecent(1,5,false));
                    }
                    case "filippo" -> {
                        title="Copertine da migliorare";
                        summary="Miniature dei video lunghi da migliorare sulla base di impressioni e percentuale di clic. I dati insufficienti non giustificano una sostituzione.";
                        capture(evidence,"editorialDiscovery",discovery);
                    }
                    case "pietro" -> {
                        title="Quando pubblicare le storie";
                        summary="Orari consigliati per i prossimi sette giorni, con copertura storica, affidabilità e verifica del calendario YouTube. Non sono dati di presenza online in tempo reale.";
                        capture(evidence,"storyTiming",()->stories.getObject().storyTiming());
                    }
                    case "nicola" -> {
                        title="SEO, retention e contenuti";
                        summary="Individua ricerche, temi e video da ottimizzare, con interventi precisi su titolo o descrizione.";
                        capture(evidence,"search",()->growth.seo(from,day));
                        capture(evidence,"editorialDiscovery",discovery);
                        capture(evidence,"related",()->leaders.get().stream().limit(3).filter(v->"VIDEO".equals(v.video().format())).limit(2).map(v->growth.related(v.video().videoId(),5)).toList());
                        capture(evidence,"videoAudit",audit);
                    }
                    default -> throw new IllegalStateException("Ruolo sconosciuto");
                }
                long available = evidence.values().stream().filter(value -> !unavailable(value)).count();
                String status = available == 0 ? "UNAVAILABLE" : available < evidence.size() ? "PARTIAL" : "READY";
                evidence.put("from", from);
                evidence.put("to", day);
                evidence.put("dataNote","Metriche YouTube con ritardo prudenziale; i dati assenti non sono zero.");
                store.saveReport(week,member.id(),status,title,summary,evidence,List.of());
                statuses.put(member.id(), status);
            } catch (GrowthHubApiBudget.Deferred deferred) {
                throw deferred;
            } catch(RuntimeException e) {
                log.warn("growth_hub_report member={} exception={}",member.id(),e.getClass().getSimpleName());
                store.saveReport(week,member.id(),"UNAVAILABLE","Report non disponibile",
                        "Una sorgente non è disponibile o il report supera i limiti. Nessun dato inventato.",
                        Map.of("status","UNAVAILABLE","from",from,"to",day),List.of());
                statuses.put(member.id(), "UNAVAILABLE");
            }
        }
        if (statuses.values().stream().noneMatch(status -> !"UNAVAILABLE".equals(status))) return "FAILED";
        return statuses.values().stream().allMatch("READY"::equals) ? "READY" : "PARTIAL";
    }

    private static boolean unavailable(Object value) {
        return value instanceof Map<?, ?> map && "UNAVAILABLE".equals(map.get("status"));
    }

    private static <T> Supplier<T> once(Supplier<T> request) {
        return new Supplier<>() {
            private boolean fetched;
            private T value;
            private RuntimeException failure;

            @Override
            public T get() {
                if (!fetched) {
                    fetched = true;
                    try { value = request.get(); }
                    catch (RuntimeException error) { failure = error; }
                }
                if (failure != null) throw failure;
                return value;
            }
        };
    }

    private Object pendingComments(LocalDate day) {
        // Keep a bounded sample of recent and older unanswered threads without retaining raw text.
        int scanned=0;
        boolean complete=true;
        Map<String,Map<String,String>> pending=new LinkedHashMap<>();
        for(int window=0;window<2;window++) {
            LocalDate from=window==0?day.minusDays(6):day.minusDays(29);
            LocalDate to=window==0?day:day.minusDays(7);
            String cursor=null;
            for(int page=0;page<2;page++) {
                var result=comments.list("CUSTOM",null,from,to,cursor,25,"published");
                scanned+=result.comments().size();
                int candidateLimit=window==0?15:25;
                for(var row:result.comments()) {
                    if(row.canReply()&&!row.hasChannelReply()&&pending.size()<candidateLimit)
                        pending.putIfAbsent(row.threadId(),Map.of("threadId",row.threadId(),
                                "commentId",row.comment().id(),"videoId",row.videoId()));
                }
                cursor=result.nextPageToken();
                if(cursor==null||cursor.isBlank())break;
            }
            complete&=cursor==null||cursor.isBlank();
        }
        return Map.of("scanned",scanned,"pendingCandidates",pending.size(),"complete",complete,
                "items",List.copyOf(pending.values()),"note","Finestre distinte per commenti recenti e arretrati, fino a 100 letture.");
    }

    private void capture(Map<String,Object> evidence,String name,Supplier<?> load) {
        try {
            if(!memory.available()) {
                performance.source(name,"Memoria sopra soglia");
                evidence.put(name,Map.of("status","UNAVAILABLE","note","Memoria container sopra soglia; approfondire dopo."));
                return;
            }
            var v=load.get();
            performance.source(name, v == null ? "Nessun dato" : null);
            evidence.put(name,v==null?Map.of("status","UNAVAILABLE"):v);
        } catch (GrowthHubApiBudget.Deferred deferred) {
            throw deferred;
        } catch(RuntimeException e) {
            String reason = e instanceof it.chewbecca.youtubeanalytics.client.GoogleApiException google
                    ? "Google HTTP " + google.getStatusCode() : e.getClass().getSimpleName();
            performance.source(name, reason);
            log.warn("growth_hub_source source={} exception={}",name,reason);
            evidence.put(name,Map.of("status","UNAVAILABLE","note","Sorgente non disponibile; controllare autorizzazione, quota o finestra."));
        }
    }
    private static String clip(String s,int n) { return s==null?"":s.length()>n?s.substring(0,n):s; }
    private static String pct(double ratio) { return String.format(Locale.ITALY,"%.2f%%",ratio*100); }
}
