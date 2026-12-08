package it.chewbecca.youtubeanalytics.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import it.chewbecca.youtubeanalytics.performance.ChannelGrowthService;
import it.chewbecca.youtubeanalytics.performance.GrowthChannelChanges;
import it.chewbecca.youtubeanalytics.performance.TimedCaptionGrowthService;
import it.chewbecca.youtubeanalytics.performance.VideoOptimizationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import static it.chewbecca.youtubeanalytics.mcp.ChewbeccaStudioMcpSupport.*;
import static it.chewbecca.youtubeanalytics.mcp.ChewbeccaStudioMcpSupport.Mode.*;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = {"app.mcp.enabled", "app.performance.enabled"}, havingValue = "true")
public class ChewbeccaGrowthMcpTools {
    @Bean
    List<SyncToolSpecification> chewbeccaGrowthTools(ChannelGrowthService growth, GrowthChannelChanges changes,
            TimedCaptionGrowthService captions, VideoOptimizationService edits, ObjectMapper json,
            @Value("${app.mcp.public-url}") String url) {
        var tool = new ChewbeccaStudioMcpSupport(json, url);
        var format = strings("ALL", "VIDEO", "SHORT");
        Map<String, Object> video = Map.of("video_id", text());
        var affiliate = object(Map.of("name", text(), "url", text()), List.of("name", "url"));
        var chapter = object(Map.of("seconds", integer(), "title", text()), List.of("seconds", "title"));
        return List.of(
            tool.tool("chewbecca_growth_seo", DATA + """
                    Analizza ricerche YouTube reali, video suggeriti, traffico e playlist. Usa le righe disponibili
                    per proporre argomenti e cluster editoriali. Le query sono del canale, non volume di mercato.
                    Default 28 giorni conclusi almeno tre giorni fa (Pacific). Non inventare metriche.
                    """, Map.of("from", text(), "to", text()), List.of(), READ,
                    args -> out(growth.seo(date(args,"from"), date(args,"to")))),
            tool.tool("chewbecca_growth_rank", DATA + """
                    Classifica i video pubblici per ricavi stimati EUR, RPM, iscritti guadagnati o conversione iscritti.
                    Preferisci un confronto per formato. Per Shorts il denominatore è engaged views.
                    Leggi copertura e note: assenza di righe non è zero. Non attribuire causalità ai risultati.
                    """, Map.of("metric", strings("REVENUE","RPM","SUBSCRIBERS","CONVERSION"), "format", format,
                        "from", text(), "to", text(), "limit", integer()), List.of("metric"), READ,
                    args -> out(growth.rank(required(args,"metric"), Objects.toString(str(args,"format"),"ALL"),
                            date(args,"from"), date(args,"to"), num(args,"limit",20)))),
            tool.tool("chewbecca_growth_evergreen", DATA + """
                    Cerca video pubblici di almeno 90 giorni in crescita confrontando due finestre di 28 giorni.
                    Rileggi benchmark, CTR, sorgenti e storico delle ottimizzazioni prima di proporre modifiche.
                    """, Map.of("format",format,"to",text(),"limit",integer()), List.of(), READ,
                    args -> out(growth.evergreen(Objects.toString(str(args,"format"),"VIDEO"),date(args,"to"),num(args,"limit",20)))),
            tool.tool("chewbecca_growth_retention", DATA + """
                    Analizza curva e segmenti di retention del video. Incrocia timestamp con la trascrizione
                    temporizzata se disponibile, individua cali/replay e raccomandazioni per gli script futuri.
                    Non trasformare correlazioni in cause certe.
                    """, Map.of("video_id",text(),"from",text(),"to",text()), List.of("video_id"), READ,
                    args -> out(growth.retention(required(args,"video_id"),date(args,"from"),date(args,"to")))),
            tool.tool("chewbecca_growth_related", DATA + """
                    Trova candidati correlati nel catalogo pubblico del canale usando titoli e tag,
                    da verificare editorialmente. Utile per link nelle descrizioni e playlist tematiche.
                    """, Map.of("video_id",text(),"limit",integer()), List.of("video_id"), READ,
                    args -> out(growth.related(required(args,"video_id"),num(args,"limit",15)))),
            tool.tool("chewbecca_growth_product_context", DATA + """
                    Legge il contesto editoriale, inclusa trascrizione se disponibile. Identifica solo opere
                    e prodotti realmente citati, distinguendo Canon e Legends. Verifica pertinenza e link
                    nella vetrina del titolare, senza inventare ASIN, prodotti o link di affiliazione.
                    YouTube Shopping non espone un endpoint pubblico per taggare i prodotti.
                    """, video, List.of("video_id"), READ,
                    args -> out(edits.context(required(args,"video_id"),true))),
            tool.tool("chewbecca_growth_prepare_links", DATA + """
                    Crea una bozza DESCRIPTION con link a video pertinenti e/o prodotti realmente citati.
                    Verifica ogni link affiliato Amazon nella vetrina del titolare prima di passarlo.
                    Mostra l'intera descrizione e usa il flusso di approvazione e applicazione
                    chewbecca_apply_video_optimization. Non inserisce tag Shopping e non pubblica.
                    """, Map.of("video_id",text(),"related_video_ids",array(text()),"affiliates",array(affiliate)),
                    List.of("video_id"), DRAFT, args -> out(growth.prepareLinks(required(args,"video_id"),
                        strings(args,"related_video_ids"),list(args,"affiliates").stream().map(item -> {
                            var r = row(item);
                            return new ChannelGrowthService.Affiliate(required(r,"name"),required(r,"url"));
                        }).toList(),edits))),
            tool.tool("chewbecca_growth_prepare_chapters", DATA + """
                    Crea bozza DESCRIPTION di capitoli verificati. Prima scarica tutti i cue temporizzati
                    con gli strumenti growth captions oppure usa timestamp forniti dall'utente.
                    Mai dedurre timestamp da un estratto senza tempi. Minimo 3 capitoli, 0:00 iniziale,
                    almeno 10 secondi ciascuno. Mostra descrizione completa, poi usa il flusso di
                    approvazione chewbecca_apply_video_optimization. Non pubblica.
                    """, Map.of("video_id",text(),"chapters",array(chapter)), List.of("video_id","chapters"), DRAFT,
                    args -> out(growth.prepareChapters(required(args,"video_id"),list(args,"chapters").stream().map(item -> {
                        var r = row(item);
                        return new ChannelGrowthService.Chapter(num(r,"seconds",-1),required(r,"title"));
                    }).toList(),edits))),
            tool.tool("chewbecca_growth_playlists", DATA + """
                    Elenca playlist del canale con visibilità e numero di elementi. Continua con nextPageToken.
                    """, Map.of("page_token",text()), List.of(), READ,
                    args -> out(changes.playlists(str(args,"page_token")))),
            tool.tool("chewbecca_growth_playlist_items", DATA + """
                    Legge una playlist del canale con posizione zero-based, video e ID dell'elemento.
                    Continua con nextPageToken. Non modifica nulla.
                    """, Map.of("playlist_id",text(),"page_token",text()), List.of("playlist_id"), READ,
                    args -> out(changes.playlistItems(required(args,"playlist_id"),str(args,"page_token")))),
            tool.tool("chewbecca_growth_playlist_suggestions", DATA + """
                    Trova video lunghi pubblici pertinenti non ancora presenti nella playlist.
                    Indica argomenti specifici (es. Ahsoka, Thrawn). Rileggi contenuto e approva
                    ogni aggiunta; nessuna modifica automatica.
                    """, Map.of("playlist_id",text(),"topics",array(text()),"limit",integer()), List.of("playlist_id","topics"), READ,
                    args -> out(growth.playlistSuggestions(required(args,"playlist_id"),strings(args,"topics"),num(args,"limit",20),changes))),
            tool.tool("chewbecca_growth_prepare_playlist_create", DATA + """
                    Prepara creazione di una playlist tematica. Default private; usa public/unlisted
                    solo se richiesto. Mostra bozza e conferma esatta. Non crea ancora la playlist.
                    """, Map.of("title",text(),"description",text(),"privacy",strings("private","unlisted","public")),
                    List.of("title"), DRAFT, args -> out(changes.prepareCreate(required(args,"title"),
                        Objects.toString(str(args,"description"),""),Objects.toString(str(args,"privacy"),"private")))),
            tool.tool("chewbecca_growth_prepare_playlist_add", DATA + """
                    Prepara aggiunta di un singolo video pubblico del canale a una playlist del canale.
                    Verifica pertinenza e duplicati. Mostra bozza e conferma esatta. Non scrive su YouTube.
                    """, Map.of("playlist_id",text(),"video_id",text()), List.of("playlist_id","video_id"), DRAFT,
                    args -> out(changes.prepareAdd(required(args,"playlist_id"),required(args,"video_id")))),
            tool.tool("chewbecca_growth_prepare_playlist_move", DATA + """
                    Prepara spostamento di un singolo elemento in playlist, con posizione zero-based.
                    Leggi la playlist prima. Nessuna rimozione; richiede una nuova bozza per ogni spostamento.
                    """, Map.of("playlist_id",text(),"item_id",text(),"position",integer()),
                    List.of("playlist_id","item_id","position"), DRAFT,
                    args -> out(changes.prepareMove(required(args,"playlist_id"),required(args,"item_id"),num(args,"position",-1)))),
            tool.tool("chewbecca_growth_localization_context", DATA + """
                    Legge il video e le traduzioni esistenti. Usa il testo originale e non alterare i fatti,
                    i link o il significato; non sovrascrivere una lingua già presente.
                    """, video,List.of("video_id"), READ,
                    args -> out(changes.localizationContext(required(args,"video_id")))),
            tool.tool("chewbecca_growth_prepare_localization", DATA + """
                    Prepara nuova localizzazione di titolo e descrizione. Traduci tutto il contenuto
                    pertinente, conserva i link e segnala eventuali parti non tradotte. Se manca la
                    lingua predefinita richiedi esplicitamente la lingua sorgente; non indovinarla.
                    Mostra bozza completa e conferma. Non pubblica.
                    """, Map.of("video_id",text(),"target_language",text(),"source_language",text(),"title",text(),"description",text()),
                    List.of("video_id","target_language","title","description"), DRAFT,
                    args -> out(changes.prepareLocalization(required(args,"video_id"),required(args,"target_language"),
                        str(args,"source_language"),required(args,"title"),Objects.toString(str(args,"description"),"")))),
            tool.tool("chewbecca_growth_preview_change", DATA + "Rileggi una bozza playlist/localizzazione non scaduta, senza pubblicare.",
                    Map.of("draft_id",text()),List.of("draft_id"),READ,args -> out(changes.preview(required(args,"draft_id")))),
            tool.tool("chewbecca_growth_apply_change", APPROVAL_NOTICE + """
                    Esegue la singola bozza playlist/localizzazione approvata. Richiede la frase
                    CONFERMO GROWTH <id>. Rivalida proprietà, stato ed ETag. Dry-run se abilitato.
                    Nessun retry automatico dopo una scrittura dall'esito incerto.
                    """, Map.of("draft_id",text(),"confirmation_text",text(),"dry_run",bool()),
                    List.of("draft_id","confirmation_text"),WRITE,
                    args -> out(changes.apply(required(args,"draft_id"),required(args,"confirmation_text"),yes(args,"dry_run")))),
            tool.tool("chewbecca_growth_caption_tracks", DATA + """
                    Elenca tracce sottotitoli del video proprietario. Solo le tracce serving sono
                    utilizzabili per il download. Google può negare l'accesso a tracce automatiche.
                    """,video,List.of("video_id"),READ,args -> out(captions.tracks(required(args,"video_id")))),
            tool.tool("chewbecca_growth_timed_transcript", DATA + """
                    Scarica cue WEBVTT originali con timestamp in millisecondi. Usa offset e nextOffset
                    fino a hasNext=false per analisi capitoli, retention e traduzione. Non inventare cue mancanti.
                    """,Map.of("video_id",text(),"track_id",text(),"offset",integer(),"limit",integer()),
                    List.of("video_id","track_id"),READ,
                    args -> out(captions.transcript(required(args,"video_id"),required(args,"track_id"),
                            num(args,"offset",0),num(args,"limit",80)))),
            tool.tool("chewbecca_growth_prepare_translated_caption", DATA + """
                    Prepara una nuova traccia tradotta WEBVTT preservando numero di cue e timestamp esatti.
                    Usa l'intera traccia sorgente; non sovrascrive le traduzioni esistenti. Mostra il VTT completo
                    e richiedi conferma solo dopo che l'utente l'ha esaminato. Limite 32 KB.
                    """,Map.of("video_id",text(),"source_track_id",text(),"language",text(),"name",text(),"translated_vtt",text()),
                    List.of("video_id","source_track_id","language","name","translated_vtt"),DRAFT,
                    args -> out(captions.prepare(required(args,"video_id"),required(args,"source_track_id"),required(args,"language"),
                            required(args,"name"),required(args,"translated_vtt")))),
            tool.tool("chewbecca_growth_preview_caption", DATA + "Mostra la traccia VTT completa salvata nella bozza.",
                    Map.of("draft_id",text()),List.of("draft_id"),READ,args -> out(captions.preview(required(args,"draft_id")))),
            tool.tool("chewbecca_growth_apply_caption", APPROVAL_NOTICE + """
                    Carica la nuova traccia tradotta solo dopo CONFERMO SOTTOTITOLI <id>.
                    Ricontrolla traccia sorgente e duplicati. ACCEPTED indica accettazione API, non serving.
                    Rispetta dry-run; nessun retry automatico dopo errore incerto.
                    """,Map.of("draft_id",text(),"confirmation_text",text(),"dry_run",bool()),
                    List.of("draft_id","confirmation_text"),WRITE,
                    args -> out(captions.apply(required(args,"draft_id"),required(args,"confirmation_text"),yes(args,"dry_run"))))
        );
    }
}
