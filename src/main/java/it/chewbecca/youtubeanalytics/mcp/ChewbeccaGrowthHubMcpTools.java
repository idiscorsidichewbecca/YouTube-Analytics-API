package it.chewbecca.youtubeanalytics.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import it.chewbecca.youtubeanalytics.growthhub.GrowthHubCoordinator;
import it.chewbecca.youtubeanalytics.growthhub.GrowthHubStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;

import static it.chewbecca.youtubeanalytics.mcp.ChewbeccaStudioMcpSupport.*;
import static it.chewbecca.youtubeanalytics.mcp.ChewbeccaStudioMcpSupport.Mode.*;

@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name={"app.mcp.enabled","app.growth-hub.enabled"},havingValue="true")
public class ChewbeccaGrowthHubMcpTools {
    @Bean
    List<SyncToolSpecification> chewbeccaGrowthHubTools(GrowthHubStore store,GrowthHubCoordinator hub,ObjectMapper json,
            @Value("${app.mcp.public-url}") String url) {
        var tool=new ChewbeccaStudioMcpSupport(json,url);
        return List.of(
            tool.tool("chewbecca_hub_status",DATA+"""
                Legge configurazione settimanale e settimane disponibili. Rispetta orari Europe/Rome,
                usa soltanto una settimana READY o PARTIAL ancora aperta. Non cambia la configurazione.
                """,Map.of(),List.of(),READ,args->out(hub.status())),
            tool.tool("chewbecca_hub_member_report",DATA+"""
                Legge il report di una persona per la settimana indicata, insieme alle attività già registrate.
                Sono dati interni del canale. L'accesso MCP è dell'amministratore, non un login individuale.
                Legge anche le proposte scadute recenti per una nuova valutazione. Non riproporre automaticamente
                lo stesso intervento: confronta i dati aggiornati e motivane la nuova rilevanza.
                Non inventare metriche o azioni. Conserva le analisi delle copertine nei report, non nella coda.
                Genera soltanto modifiche eseguibili con valore originale e nuovo valore. Non forzare il numero di proposte. Non approva e non esegue attività.
                """,Map.of("week_id",text(),"member_id",strings("simone","matteo-galli","matteo-segalla","filippo","pietro","nicola")),
                List.of("week_id","member_id"),READ,args->{
                    String week=required(args,"week_id"),member=required(args,"member_id");
                    var overview=store.overview(member);
                    return out(Map.of("week",store.week(week),"reports",overview.reports().stream()
                            .filter(r->r.weekId().equals(week)).toList(),"tasks",store.tasks(member,week),
                            "activeCount",overview.activeCount(),"limit",overview.limit(),
                            "expired",overview.tasks().stream().filter(t->"EXPIRED".equals(t.status())).limit(10).toList()));
                }),
            tool.tool("chewbecca_hub_stage_video_action",DATA+"""
                Registra una proposta testuale precisa assegnata al responsabile indicato per una settimana aperta.
                Galli: performance; Segalla: monetizzazione; Nicola: SEO; Simone: metadati di contenuti già caricati;
                Filippo: metadati Shorts già caricati. Mai attività manuali da approvare. Nessuna immagine o MP4.
                Prima usa metriche, contesto e storico del video per verificare pertinenza e cooldown.
                Massimo 10 proposte a persona, anche considerando quelle ancora attive delle settimane passate.
                Se una proposta è scaduta, riproponila soltanto se nuovi dati giustificano un nuovo intervento.
                Per TITLE genera tre alternative distinte e indica una sola scelta A/B/C. Per DESCRIPTION
                fornisci un testo completo e scelta A; mantieni link e capitoli esistenti. Non fare supposizioni.
                La dashboard mostra il valore prima e dopo. Solo il responsabile assegnato autenticato può approvare la revisione
                in dashboard. Questa azione NON approva né modifica YouTube e non genera copertine.
                """,Map.of("week_id",text(),"member_id",strings("simone","matteo-galli","matteo-segalla","filippo","nicola"),"video_id",text(),"action",strings("TITLE","DESCRIPTION"),
                        "reason",text(),"options",array(text()),"choice",strings("A","B","C")),
                List.of("week_id","member_id","video_id","action","reason","options","choice"),APPROVAL,
                args->out(hub.stageVideo(required(args,"week_id"),required(args,"member_id"),required(args,"video_id"),required(args,"action"),
                        required(args,"reason"),strings(args,"options"),required(args,"choice")))),
            tool.tool("chewbecca_hub_stage_comment_action",DATA+"""
                Registra una proposta di risposta esatta per Matteo Galli. Leggi il thread completo e verifica la
                correttezza, non proporre risposte a spam, insulti, provocazioni o commenti già risposti.
                Una sola risposta per thread; prima e dopo vengono mostrati in dashboard. Il task è PENDING:
                non approva, non pubblica, non simula conferme. Matteo Galli autenticato decide sulla revisione esatta.
                """,Map.of("week_id",text(),"thread_id",text(),"comment_id",text(),"reply",text(),"reason",text()),
                List.of("week_id","thread_id","comment_id","reply","reason"),APPROVAL,
                args->out(hub.stageComment(required(args,"week_id"),required(args,"thread_id"),required(args,"comment_id"),
                        required(args,"reply"),required(args,"reason"))))
        );
    }
}
