package it.chewbecca.youtubeanalytics.growthhub;

import it.chewbecca.youtubeanalytics.community.CommunityManager;
import it.chewbecca.youtubeanalytics.meta.service.InstagramAnalyticsService;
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

import static it.chewbecca.youtubeanalytics.growthhub.GrowthHubStore.TaskInput;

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
    private final YouTubePublicationCalendar calendar;
    private final GrowthHubMemoryGuard memory;

    public GrowthHubReportBuilder(GrowthHubStore store,PerformanceAdvisor advisor,ChannelGrowthService growth,
                                  VideoOptimizationService edits,CommunityManager comments,InstagramAnalyticsService instagram,
                                  YouTubePublicationCalendar calendar,GrowthHubMemoryGuard memory) {
        this.store=store;this.advisor=advisor;this.growth=growth;this.edits=edits;
        this.comments=comments;this.instagram=instagram;this.calendar=calendar;this.memory=memory;
    }

    /** One sequential run, six independent reports, one bounded payload per person. */
    public String generate(GrowthHubStore.Week week) {
        LocalDate day=week.scheduledAt().atZoneSameInstant(ZoneId.of("America/Los_Angeles")).toLocalDate().minusDays(3);
        LocalDate from=day.minusDays(27);
        var shared=new HashMap<String,Object>();
        int good=0;
        for(var member:store.members()) {
            var evidence=new LinkedHashMap<String,Object>();
            evidence.put("from",from);evidence.put("to",day);
            evidence.put("dataNote","Metriche YouTube con ritardo prudenziale; i dati assenti non sono zero.");
            List<TaskInput> tasks=new ArrayList<>();
            String title,summary;
            try {
                switch(member.id()) {
                    case "simone" -> {
                        title="Produzione e calendario";
                        summary="Organizza le prossime pubblicazioni e usa i contenuti che attirano pubblico come spunto editoriale.";
                        capture(evidence,"leaders",()->advisor.leaders(day.minusDays(6),day,5));
                        capture(evidence,"shorts",()->growth.rank("SUBSCRIBERS","SHORT",from,day,5));
                        capture(evidence,"calendar",()->calendar.between(week.scheduledAt().toInstant(),week.scheduledAt().plusDays(7).toInstant())
                                .stream().limit(30).toList());
                        tasks.add(TaskInput.manual("channel","simone:calendar","Controlla il calendario dei prossimi 7 giorni","Pianifica video, Shorts e Reel senza sovrapposizioni; verifica gli asset prima della pubblicazione."));
                        tasks.add(TaskInput.manual("channel","simone:ideas","Scegli i prossimi video da registrare","Usa i leader della settimana e coordina i temi con Nicola."));
                    }
                    case "matteo-galli" -> {
                        title="Performance e crescita";
                        summary="Controlla l'andamento del canale, le opportunità di approfondimento e i contenuti evergreen.";
                        capture(evidence,"channel",()->advisor.channelMetrics(from,day,List.of("CORE","ENGAGEMENT","RATIOS","TRAFFIC")));
                        capture(evidence,"evergreen",()->growth.evergreen("VIDEO",day,10));
                        capture(evidence,"subscriberLeaders",()->growth.rank("SUBSCRIBERS","VIDEO",from,day,10));
                        capture(evidence,"videoAudit",()->audit(shared,day));
                        tasks.add(TaskInput.manual("channel","galli:performance","Valuta crescita, watch time e iscritti","Confronta le metriche e approfondisci le anomalie, senza attribuire causalità automatica."));
                        tasks.add(TaskInput.manual("channel","galli:evergreen","Valuta i video evergreen in ripresa","Controlla i candidati, l'origine del traffico e la storia delle modifiche."));
                    }
                    case "matteo-segalla" -> {
                        title="Ricavi e ottimizzazioni";
                        summary="Esamina ricavi stimati, RPM/CPM e risultati delle modifiche già applicate.";
                        capture(evidence,"revenue",()->growth.rank("REVENUE","ALL",from,day,10));
                        capture(evidence,"rpm",()->growth.rank("RPM","VIDEO",from,day,10));
                        capture(evidence,"recentOptimizations",()->edits.reviewRecent(1,5,false));
                        tasks.add(TaskInput.manual("channel","segalla:review","Verifica le ottimizzazioni recenti","Controlla le finestre disponibili, idealmente 14 o 28 giorni. Segnala gli interventi da mantenere."));
                        tasks.add(TaskInput.manual("channel","segalla:revenue","Valuta le opportunità di monetizzazione","Confronta ricavi, RPM, CPM e copertura; non confondere ricavi stimati e commissioni affiliate."));
                    }
                    case "filippo" -> {
                        title="Copertine e Shorts";
                        summary="Ricevi segnalazioni sulle copertine meritevoli di verifica. Nessuna immagine viene generata, caricata o archiviata dal Growth Hub.";
                        capture(evidence,"thumbnailCandidates",()->{
                            var audit=audit(shared,day);
                            var candidates=audit.videos().stream().filter(r->r.priorityScore()>0&&r.peerCount()>=3
                                    &&r.firstWeekImpressions()!=null&&r.firstWeekImpressions()>=500
                                    &&r.firstWeekCtr()!=null&&r.benchmarkCtrMedian()!=null
                                    &&r.firstWeekCtr()<r.benchmarkCtrMedian()*.8).limit(5).toList();
                            for(var row:candidates) tasks.add(TaskInput.manual(row.video().videoId(),"filippo:thumbnail:"+row.video().videoId(),
                                    "Valuta la copertina: "+clip(row.video().title(),145),
                                    "CTR prima settimana "+pct(row.firstWeekCtr())+" vs mediana comparabili "+pct(row.benchmarkCtrMedian())
                                            +", "+row.firstWeekImpressions()+" impressioni, "+row.peerCount()+" comparabili. Verifica anche titolo e retention."));
                            return Map.of("candidates",candidates,"auditCoverage",audit.total(),"note","Soglia di approfondimento, non prova che la copertina sia la causa.");
                        });
                        capture(evidence,"shorts",()->growth.rank("SUBSCRIBERS","SHORT",from,day,8));
                        tasks.add(TaskInput.manual("channel","filippo:shorts","Scegli gli Shorts da produrre","Analizza i formati che portano iscritti e concorda il calendario con Simone."));
                    }
                    case "pietro" -> {
                        title="Instagram e community";
                        summary="Controlla i contenuti Instagram e i commenti YouTube che attendono una risposta.";
                        capture(evidence,"instagram",()->instagram.summary(from,day));
                        capture(evidence,"pendingComments",()->pendingComments(week.scheduledAt().atZoneSameInstant(ZoneId.of("Europe/Rome")).toLocalDate().minusDays(1)));
                        tasks.add(TaskInput.manual("channel","pietro:stories","Organizza le storie della settimana","Prepara quiz, dibattiti e promozioni delle prossime uscite senza generazione automatica di immagini."));
                        tasks.add(TaskInput.manual("channel","pietro:comments","Verifica i commenti senza risposta","Rispondi ai commenti pertinenti, evita spam e provocazioni. Le bozze automatiche devono essere approvate singolarmente."));
                    }
                    case "nicola" -> {
                        title="SEO, retention e contenuti";
                        summary="Individua ricerche, temi e video da ottimizzare, con interventi precisi su titolo o descrizione.";
                        capture(evidence,"search",()->growth.seo(from,day));
                        capture(evidence,"videoAudit",()->{
                            var report=audit(shared,day);
                            for(var row:report.videos().stream().filter(r->r.priorityScore()>0).limit(3).toList())
                                tasks.add(TaskInput.manual(row.video().videoId(),"nicola:seo:"+row.video().videoId(),
                                        "Approfondisci SEO: "+clip(row.video().title(),155),
                                        "Verifica ricerche, promessa del titolo, retention e storico. Prepara una proposta esatta solo se giustificata."));
                            return report;
                        });
                        tasks.add(TaskInput.manual("channel","nicola:topics","Proponi nuovi argomenti e collegamenti","Usa le ricerche reali del canale; controlla playlist, capitoli e link interni."));
                    }
                    default -> throw new IllegalStateException("Ruolo sconosciuto");
                }
                boolean partial=evidence.values().stream().anyMatch(v->v instanceof Map<?,?> m&&"UNAVAILABLE".equals(m.get("status")));
                store.saveReport(week,member.id(),partial?"PARTIAL":"READY",title,summary,evidence,tasks);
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
