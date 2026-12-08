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
    private final GrowthHubMemoryGuard memory;
    private final GrowthHubChannelScore channelScore;
    private final it.chewbecca.youtubeanalytics.performance.GrowthChannelChanges changes;

    public GrowthHubReportBuilder(GrowthHubStore store,PerformanceAdvisor advisor,ChannelGrowthService growth,
                                  VideoOptimizationService edits,CommunityManager comments,InstagramAnalyticsService instagram,
                                  YouTubePublicationCalendar calendar,GrowthHubMemoryGuard memory,ObjectProvider<InstagramQuizService> stories,GrowthHubChannelScore channelScore,it.chewbecca.youtubeanalytics.performance.GrowthChannelChanges changes) {
        this.store=store;this.advisor=advisor;this.growth=growth;this.edits=edits;
        this.comments=comments;this.instagram=instagram;this.calendar=calendar;this.memory=memory;this.stories=stories;this.channelScore=channelScore;this.changes=changes;
    }

    /** One sequential run, six independent reports, one bounded payload per person. */
    public String generate(GrowthHubStore.Week week) {
        LocalDate day=week.scheduledAt().atZoneSameInstant(ZoneId.of("America/Los_Angeles")).toLocalDate().minusDays(3);
        LocalDate from=day.minusDays(27);
        var shared=new HashMap<String,Object>();
        int good=0;
        if(memory.available())try{channelScore.refresh(day);}catch(RuntimeException e){log.warn("growth_hub_channel_score unavailable exception={}",e.getClass().getSimpleName());}
        for(var member:store.members()) {
            var evidence=new LinkedHashMap<String,Object>();
            evidence.put("from",from);evidence.put("to",day);
            evidence.put("dataNote","Metriche YouTube con ritardo prudenziale; i dati assenti non sono zero.");
            String title,summary;
            try {
                switch(member.id()) {
                    case "simone" -> {
                        title="Produzione e calendario";
                        summary="Organizza le prossime pubblicazioni e usa i contenuti che attirano pubblico come spunto editoriale.";
                        capture(evidence,"leaders",()->advisor.leaders(day.minusDays(6),day,5));
                        capture(evidence,"shorts",()->growth.rank("SUBSCRIBERS","SHORT",from,day,5));
                        capture(evidence,"retention",()->{
                            var leaders=advisor.leaders(day.minusDays(6),day,3);
                            return leaders.stream().filter(v->"VIDEO".equals(v.video().format())).limit(2).map(v->Map.of("video",v.video(),"retention",growth.retention(v.video().videoId(),from,day))).toList();
                        });
                        capture(evidence,"calendar",()->calendar.between(week.scheduledAt().toInstant(),week.scheduledAt().plusDays(7).toInstant())
                                .stream().limit(30).toList());
                    }
                    case "matteo-galli" -> {
                        title="Performance e crescita";
                        summary="Andamento del canale, contenuti evergreen e commenti YouTube candidati a risposta.";
                        capture(evidence,"channel",()->advisor.channelMetrics(from,day,List.of("CORE","ENGAGEMENT","RATIOS","TRAFFIC")));
                        capture(evidence,"evergreen",()->growth.evergreen("VIDEO",day,10));
                        capture(evidence,"playlists",()->changes.playlists(null));
                        capture(evidence,"subscriberLeaders",()->growth.rank("SUBSCRIBERS","VIDEO",from,day,10));
                        capture(evidence,"videoAudit",()->audit(shared,day));
                        capture(evidence,"pendingComments",()->pendingComments(week.scheduledAt().atZoneSameInstant(ZoneId.of("Europe/Rome")).toLocalDate().minusDays(1)));
                    }
                    case "matteo-segalla" -> {
                        title="Ricavi e ottimizzazioni";
                        summary="Esamina ricavi stimati, RPM/CPM e risultati delle modifiche già applicate.";
                        capture(evidence,"revenue",()->growth.rank("REVENUE","ALL",from,day,10));
                        capture(evidence,"rpm",()->growth.rank("RPM","VIDEO",from,day,10));
                        capture(evidence,"recentOptimizations",()->edits.reviewRecent(1,5,false));
                    }
                    case "filippo" -> {
                        title="Copertine da migliorare";
                        summary="Miniature dei video lunghi da migliorare sulla base di impressioni e percentuale di clic. I dati insufficienti non giustificano una sostituzione.";
                        capture(evidence,"thumbnailCandidates",()->{
                            var audit=audit(shared,day);
                            var candidates=audit.videos().stream().filter(r->r.priorityScore()>0&&r.peerCount()>=3
                                    &&r.firstWeekImpressions()!=null&&r.firstWeekImpressions()>=500
                                    &&r.firstWeekCtr()!=null&&r.benchmarkCtrMedian()!=null
                                    &&r.firstWeekCtr()<r.benchmarkCtrMedian()*.8).limit(5).toList();
                            return Map.of("candidates",candidates,"observations",audit.videos().stream().filter(r->r.firstWeekImpressions()!=null&&r.firstWeekCtr()!=null).filter(r->candidates.stream().noneMatch(c->c.video().videoId().equals(r.video().videoId()))).limit(5).toList(),"auditCoverage",audit.total(),"note","Confronto con video simili alla stessa età. Un CTR basso può dipendere anche da titolo e pubblico.");
                        });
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
                        capture(evidence,"related",()->advisor.leaders(day.minusDays(6),day,3).stream().filter(v->"VIDEO".equals(v.video().format())).limit(2).map(v->growth.related(v.video().videoId(),5)).toList());
                        capture(evidence,"videoAudit",()->{
                            var report=audit(shared,day);
                            return report;
                        });
                    }
                    default -> throw new IllegalStateException("Ruolo sconosciuto");
                }
                boolean partial=evidence.values().stream().anyMatch(v->v instanceof Map<?,?> m&&"UNAVAILABLE".equals(m.get("status")));
                store.saveReport(week,member.id(),partial?"PARTIAL":"READY",title,summary,evidence,List.of());
                if(!partial)good++;
            } catch(RuntimeException e) {
                log.warn("growth_hub_report member={} exception={}",member.id(),e.getClass().getSimpleName());
                store.saveReport(week,member.id(),"UNAVAILABLE","Report non disponibile",
                        "Una sorgente non è disponibile o il report supera i limiti. Nessun dato inventato.",
                        Map.of("status","UNAVAILABLE","from",from,"to",day),List.of());
            }
        }
        return good==6?"READY":"PARTIAL";
    }

    private PerformanceAdvisor.Audit audit(Map<String,Object> shared,LocalDate day) {
        return (PerformanceAdvisor.Audit)shared.computeIfAbsent("videos",k->advisor.audit("VIDEO",day.minusDays(83),day,1,10,edits.cooling()));
    }

    private Object pendingComments(LocalDate day) {
        // Use the previous seven Italian calendar days. Never retain author identifiers or raw text in a report.
        String cursor=null;int scanned=0;
        Map<String,Map<String,String>> pending=new LinkedHashMap<>();
        for(int p=0;p<2;p++) {
            var result=comments.list("CUSTOM",null,day.minusDays(6),day,cursor,20,"published");
            scanned+=result.comments().size();
            for(var row:result.comments()) {
                if(row.canReply()&&!row.hasChannelReply()&&pending.size()<10)
                    pending.putIfAbsent(row.threadId(),Map.of("threadId",row.threadId(),"commentId",row.comment().id(),"videoId",row.videoId()));
            }
            cursor=result.nextPageToken();if(cursor==null||cursor.isBlank())break;
        }
        return Map.of("scanned",scanned,"pendingCandidates",pending.size(),"complete",cursor==null||cursor.isBlank(),
                "items",List.copyOf(pending.values()),"note","Massimo due pagine; usa MCP community per approfondire. Nessuna risposta inviata.");
    }

    private void capture(Map<String,Object> evidence,String name,Supplier<?> load) {
        try {
            if(!memory.available()) {
                evidence.put(name,Map.of("status","UNAVAILABLE","note","Memoria container sopra soglia; approfondire dopo."));
                return;
            }
            var v=load.get();
            evidence.put(name,v==null?Map.of("status","UNAVAILABLE"):v);
        } catch(RuntimeException e) {
            log.warn("growth_hub_source source={} exception={}",name,e.getClass().getSimpleName());
            evidence.put(name,Map.of("status","UNAVAILABLE","note","Sorgente non disponibile; controllare autorizzazione, quota o finestra."));
        }
    }
    private static String clip(String s,int n) { return s==null?"":s.length()>n?s.substring(0,n):s; }
    private static String pct(double ratio) { return String.format(Locale.ITALY,"%.2f%%",ratio*100); }
}
