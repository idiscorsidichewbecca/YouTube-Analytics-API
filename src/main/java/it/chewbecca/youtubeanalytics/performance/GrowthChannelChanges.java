package it.chewbecca.youtubeanalytics.performance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import it.chewbecca.youtubeanalytics.client.YouTubeStudioClient;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

import static it.chewbecca.youtubeanalytics.client.YouTubeStudioClient.DATA;

@Service
public class GrowthChannelChanges {
    private final YouTubeStudioClient youtube;
    private final GoogleAccessTokenService tokens;
    private final ObjectMapper json;
    private final boolean dryRun;
    // Intentionally transient, bounded, and one-shot. No YouTube content or credentials in persistent storage.
    private final Cache<String, Draft> drafts = Caffeine.newBuilder().maximumSize(30)
            .expireAfterWrite(Duration.ofMinutes(30)).build();

    public GrowthChannelChanges(YouTubeStudioClient youtube, GoogleAccessTokenService tokens, ObjectMapper json,
                                @Value("${app.performance.dry-run:true}") boolean dryRun) {
        this.youtube = youtube;
        this.tokens = tokens;
        this.json = json;
        this.dryRun = dryRun;
    }

    private String owner() { return tokens.requireCredential().getChannelId(); }

    private static String validId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,150}")) throw new IllegalArgumentException("ID YouTube non valido");
        return id;
    }

    private static String videoId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{11}")) throw new IllegalArgumentException("ID video non valido");
        return id;
    }

    private static String nonBlank(String value, int maxBytes, String label) {
        if (value == null || value.isBlank() || value.getBytes(StandardCharsets.UTF_8).length > maxBytes)
            throw new IllegalArgumentException(label + " mancante o troppo lungo");
        return value;
    }

    private static String description(String value) {
        if (value == null || value.getBytes(StandardCharsets.UTF_8).length > 5000)
            throw new IllegalArgumentException("Descrizione oltre 5000 byte o mancante");
        return value;
    }

    private static String language(String value) {
        if (value == null || !value.matches("[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8}){0,3}"))
            throw new IllegalArgumentException("Lingua BCP-47 non valida");
        return value;
    }

    private static Map<String,Object> pageParams(Map<String,Object> base, String pageToken) {
        var params = new LinkedHashMap<>(base);
        params.put("maxResults", 50);
        if (pageToken != null && !pageToken.isBlank()) {
            if (pageToken.length() > 2000) throw new IllegalArgumentException("Page token non valido");
            params.put("pageToken", pageToken);
        }
        return params;
    }

    private JsonNode page(String resource, Map<String,Object> params) {
        var result = youtube.get(DATA, resource, params);
        if (result == null || !result.path("items").isArray())
            throw new IllegalStateException("Risposta YouTube incompleta");
        return result;
    }

    public JsonNode playlists(String pageToken) {
        return page("playlists", pageParams(Map.of("mine", true, "part", "snippet,status,contentDetails"), pageToken));
    }

    public JsonNode playlistItems(String playlistId, String pageToken) {
        ownedPlaylist(playlistId);
        return page("playlistItems", pageParams(Map.of("playlistId", playlistId, "part", "snippet,contentDetails"), pageToken));
    }

    private JsonNode ownedPlaylist(String id) {
        if (validId(id).equals(tokens.requireCredential().getUploadsPlaylistId()))
            throw new IllegalArgumentException("Playlist di sistema non modificabile");
        var node = page("playlists", Map.of("id", id, "part", "snippet,status,contentDetails")).path("items").path(0);
        if (!owner().equals(node.path("snippet").path("channelId").asText()))
            throw new IllegalArgumentException("Playlist del canale non trovata");
        return node;
    }

    private JsonNode ownedVideo(String id) {
        var node = page("videos", Map.of("id", videoId(id), "part", "snippet,status,localizations")).path("items").path(0);
        if (!owner().equals(node.path("snippet").path("channelId").asText()))
            throw new IllegalArgumentException("Video del canale non trovato");
        return node;
    }

    public JsonNode localizationContext(String id) { return ownedVideo(id); }

    private boolean titleExists(String title) {
        String token = null;
        for (int i = 0; i < 20; i++) {
            var result = playlists(token);
            for (var item : result.path("items")) {
                if (title.strip().equalsIgnoreCase(item.path("snippet").path("title").asText().strip())) return true;
            }
            token = result.path("nextPageToken").asText(null);
            if (token == null || token.isBlank()) return false;
        }
        throw new IllegalStateException("Troppe playlist: verifica duplicati manualmente");
    }

    private boolean containsVideo(String playlistId, String id) {
        return !page("playlistItems", Map.of("playlistId", playlistId, "videoId", id, "part", "id"))
                .path("items").isEmpty();
    }

    private JsonNode playlistItem(String playlistId, String itemId) {
        var item = page("playlistItems", Map.of("id", validId(itemId), "part", "snippet,contentDetails")).path("items").path(0);
        if (!playlistId.equals(item.path("snippet").path("playlistId").asText()) ||
                !"youtube#video".equals(item.path("snippet").path("resourceId").path("kind").asText()))
            throw new IllegalArgumentException("Elemento della playlist non trovato");
        return item;
    }

    public Preview prepareCreate(String title, String description, String privacy) {
        title = nonBlank(title, 150, "Titolo playlist");
        description = description(description);
        if (!Set.of("private", "unlisted", "public").contains(privacy)) throw new IllegalArgumentException("Privacy non valida");
        if (titleExists(title)) throw new IllegalArgumentException("Playlist omonima già esistente");
        return stage("PLAYLIST_CREATE", Map.of("title", title, "description", description, "privacy", privacy),
                json.createObjectNode());
    }

    public Preview prepareAdd(String playlistId, String id) {
        var playlist = ownedPlaylist(playlistId);
        var video = ownedVideo(id);
        if (!"public".equals(video.path("status").path("privacyStatus").asText()))
            throw new IllegalArgumentException("Aggiungi soltanto video pubblici del canale");
        if (containsVideo(playlistId, id)) throw new IllegalArgumentException("Video già presente");
        return stage("PLAYLIST_ADD", Map.of("playlistId", playlistId, "videoId", id,
                "playlistTitle", playlist.path("snippet").path("title").asText(),
                "videoTitle", video.path("snippet").path("title").asText()), snapshot(playlist, video));
    }

    public Preview prepareMove(String playlistId, String itemId, int position) {
        var playlist = ownedPlaylist(playlistId);
        var item = playlistItem(playlistId, itemId);
        int old = item.path("snippet").path("position").asInt(-1);
        int count = playlist.path("contentDetails").path("itemCount").asInt(-1);
        if (position < 0 || position >= count || old < 0 || old == position)
            throw new IllegalArgumentException("Posizione non valida o invariata (indice zero-based)");
        return stage("PLAYLIST_MOVE", Map.of("playlistId", playlistId, "itemId", itemId,
                "position", position, "previousPosition", old, "title", item.path("snippet").path("title").asText(),"playlistTitle",playlist.path("snippet").path("title").asText()),
                snapshot(playlist, item));
    }

    public Preview prepareLocalization(String id, String targetLanguage, String sourceLanguage, String title, String description) {
        var video = ownedVideo(id);
        var snippet = video.path("snippet");
        targetLanguage = language(targetLanguage);
        title = nonBlank(title, 100, "Titolo tradotto");
        description = description(description);
        String existing = snippet.path("defaultLanguage").asText("");
        String source = existing.isBlank() ? language(sourceLanguage) : existing;
        if (source.equalsIgnoreCase(targetLanguage)) throw new IllegalArgumentException("Lingua di destinazione uguale alla sorgente");
        if (video.path("localizations").has(targetLanguage))
            throw new IllegalArgumentException("Traduzione già esistente: nessuna sovrascrittura automatica");
        return stage("LOCALIZATION_ADD", Map.of("videoId", id, "sourceLanguage", source, "targetLanguage", targetLanguage,
                "title", title, "description", description, "originalTitle",snippet.path("title").asText(),"originalDescription",snippet.path("description").asText()), snapshot(video));
    }

    private JsonNode snapshot(JsonNode... nodes) {
        var arr = json.createArrayNode();
        for (var node : nodes) {
            var etag = node.path("etag").asText("");
            if (etag.isBlank()) throw new IllegalStateException("ETag YouTube assente; operazione non sicura");
            arr.add(etag);
        }
        return arr;
    }

    private Preview stage(String action, Map<String,Object> data, JsonNode expected) {
        String id = UUID.randomUUID().toString();
        var preview = new Preview(id, action, Map.copyOf(data), "CONFERMO GROWTH " + id,
                "Bozza valida 30 minuti; nessuna modifica a YouTube. Dry-run globale: " + dryRun);
        drafts.put(id, new Draft(owner(), preview, expected));
        return preview;
    }

    public Preview preview(String id) { return draft(id).preview(); }

    private Draft draft(String id) {
        var draft = drafts.getIfPresent(id);
        if (draft == null || !owner().equals(draft.owner()))
            throw new IllegalArgumentException("Bozza non trovata o scaduta; preparane una nuova");
        return draft;
    }

    @org.springframework.cache.annotation.CacheEvict(cacheNames = {"channelMetadata", "videoCatalog", "thumbnailAudit", "recentPerformance", "historicPerformance", "shortPublishingRecommendation"}, allEntries = true, condition = "!#p2")
    public synchronized Object apply(String id, String confirmation, boolean simulate) {
        var draft = draft(id);
        var preview = draft.preview();
        if (!preview.confirmation().equals(confirmation)) throw new IllegalArgumentException("Conferma non corrispondente alla bozza");
        return execute(draft,simulate,true);
    }

    /** Move a freshly prepared draft into the authenticated Hub approval lifecycle. */
    public synchronized Draft detachForHub(String id) {
        var d=draft(id);
        if(!drafts.asMap().remove(id,d))throw new IllegalStateException("Bozza non disponibile");
        return d;
    }

    /** Only the Hub worker may invoke this method after claiming an authenticated approval.
     * The persisted immutable draft retains its original ownership and ETag checks. */
    @org.springframework.cache.annotation.CacheEvict(cacheNames = {"channelMetadata", "videoCatalog", "thumbnailAudit", "recentPerformance", "historicPerformance", "shortPublishingRecommendation"}, allEntries = true, condition = "!#p1")
    public synchronized Object applyHub(Draft d,boolean simulate) {
        if(d==null||!owner().equals(d.owner()))throw new IllegalStateException("Canale cambiato");
        return execute(d,simulate,false);
    }

    private Object execute(Draft draft,boolean simulate,boolean transientDraft) {
        var preview=draft.preview();
        String id=preview.id();
        // Scope is required even for a simulated write to confirm readiness.
        tokens.requireForceSslScope();
        var data = preview.data();
        JsonNode response;
        String action = preview.action();
        String resource;
        String part;
        boolean put;
        String etag = null;
        Object body;
        switch (action) {
            case "PLAYLIST_CREATE" -> {
                if (titleExists((String)data.get("title"))) throw new IllegalStateException("Playlist omonima apparsa dopo la bozza");
                resource = "playlists"; part = "snippet,status"; put = false;
                body = Map.of("snippet", Map.of("title", data.get("title"), "description", data.get("description")),
                        "status", Map.of("privacyStatus", data.get("privacy")));
            }
            case "PLAYLIST_ADD" -> {
                String playlistId = (String)data.get("playlistId"), vid = (String)data.get("videoId");
                var playlist = ownedPlaylist(playlistId); var video = ownedVideo(vid);
                unchanged(draft, snapshot(playlist, video));
                if (!"public".equals(video.path("status").path("privacyStatus").asText()) || containsVideo(playlistId, vid))
                    throw new IllegalStateException("Video non più pubblico o già presente");
                resource = "playlistItems"; part = "snippet"; put = false;
                body = Map.of("snippet", Map.of("playlistId", playlistId, "resourceId", Map.of("kind", "youtube#video", "videoId", vid)));
            }
            case "PLAYLIST_MOVE" -> {
                String playlistId = (String)data.get("playlistId"), itemId = (String)data.get("itemId");
                var playlist = ownedPlaylist(playlistId); var item = playlistItem(playlistId, itemId);
                unchanged(draft, snapshot(playlist, item));
                resource = "playlistItems"; part = "snippet"; put = true;
                etag = item.path("etag").asText();
                body = Map.of("id", itemId, "snippet", Map.of("playlistId", playlistId, "position", data.get("position"),
                        "resourceId", Map.of("kind", "youtube#video", "videoId",
                                item.path("snippet").path("resourceId").path("videoId").asText())));
            }
            case "LOCALIZATION_ADD" -> {
                var video = ownedVideo((String)data.get("videoId"));
                unchanged(draft, snapshot(video));
                String lang = (String)data.get("targetLanguage");
                ObjectNode localized = video.path("localizations").isObject()
                        ? ((ObjectNode)video.path("localizations")).deepCopy() : json.createObjectNode();
                if (localized.has(lang)) throw new IllegalStateException("Traduzione già presente");
                localized.putObject(lang).put("title", (String)data.get("title")).put("description", (String)data.get("description"));
                var update = new LinkedHashMap<String,Object>();
                update.put("id", data.get("videoId"));
                update.put("localizations", localized);
                part = "localizations";
                if (video.path("snippet").path("defaultLanguage").asText("").isBlank()) {
                    var snippet = json.createObjectNode();
                    for (String key : List.of("title", "description", "categoryId", "tags", "defaultAudioLanguage")) {
                        if (video.path("snippet").hasNonNull(key)) snippet.set(key, video.path("snippet").get(key));
                    }
                    if (!snippet.hasNonNull("title") || !snippet.hasNonNull("categoryId"))
                        throw new IllegalStateException("Snippet incompleto");
                    snippet.put("defaultLanguage", (String)data.get("sourceLanguage"));
                    update.put("snippet", snippet); part = "snippet,localizations";
                }
                resource = "videos"; put = true; etag = video.path("etag").asText(); body = update;
            }
            default -> throw new IllegalStateException("Operazione sconosciuta");
        }
        if (simulate || dryRun) return Map.of("draftId", id, "status", "DRY_RUN", "action", action);
        if (!owner().equals(draft.owner())) throw new IllegalStateException("Canale cambiato");
        // Consume before sending. A timeout is never followed by an automatic retry.
        if (transientDraft && !drafts.asMap().remove(id, draft)) throw new IllegalStateException("Bozza già utilizzata o scaduta");
        response = youtube.write(DATA, resource, Map.of("part", part), body, put, etag);
        if (response == null || response.path("id").asText("").isBlank())
            throw new IllegalStateException("Esito non confermato: rileggi YouTube prima di riprovare");
        return Map.of("draftId", id, "action", action, "status", "APPLIED", "youtubeId", response.path("id").asText());
    }

    private static void unchanged(Draft draft, JsonNode current) {
        if (!draft.expected().equals(current)) throw new IllegalStateException("Dati modificati: prepara una nuova bozza");
    }

    public record Preview(String id, String action, Map<String,Object> data, String confirmation, String note) {}
    public record Draft(String owner, Preview preview, JsonNode expected) {}
}
