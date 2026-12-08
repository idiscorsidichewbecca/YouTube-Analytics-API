package it.chewbecca.youtubeanalytics.performance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import it.chewbecca.youtubeanalytics.client.GoogleApiException;
import it.chewbecca.youtubeanalytics.client.YouTubeStudioClient;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;

import static it.chewbecca.youtubeanalytics.client.YouTubeStudioClient.DATA;

@Service
public class TimedCaptionGrowthService {
    private static final int MAX_DOWNLOAD = 512 * 1024;
    private static final int MAX_TRANSLATION = 32 * 1024;
    private static final Pattern TIME = Pattern.compile("^(?:(\\d{2,}):)?(\\d{2}):(\\d{2})\\.(\\d{3})$");
    private static final Pattern CUE = Pattern.compile("^\\s*(\\S+)\\s+-->\\s+(\\S+)(?:\\s+.*)?$");
    private final YouTubeStudioClient youtube;
    private final GoogleAccessTokenService tokens;
    private final RestClient rest;
    private final ObjectMapper json;
    private final boolean dryRun;
    private final Cache<String, Draft> drafts = Caffeine.newBuilder().maximumSize(12)
            .expireAfterWrite(Duration.ofMinutes(30)).build();

    public TimedCaptionGrowthService(YouTubeStudioClient youtube, GoogleAccessTokenService tokens, RestClient googleRestClient,
                                     ObjectMapper json, @Value("${app.performance.dry-run:true}") boolean dryRun) {
        this.youtube = youtube;
        this.tokens = tokens;
        this.rest = googleRestClient;
        this.json = json;
        this.dryRun = dryRun;
    }

    private String owner() { return tokens.requireCredential().getChannelId(); }

    public JsonNode tracks(String videoId) {
        if (videoId == null || !videoId.matches("[A-Za-z0-9_-]{11}")) throw new IllegalArgumentException("Video ID non valido");
        var video = youtube.get(DATA, "videos", Map.of("id", videoId, "part", "snippet")).path("items").path(0);
        if (!owner().equals(video.path("snippet").path("channelId").asText()))
            throw new IllegalArgumentException("Video del canale non trovato");
        tokens.requireForceSslScope();
        var result = youtube.get(DATA, "captions", Map.of("videoId", videoId, "part", "snippet"));
        if (result == null || !result.path("items").isArray()) throw new IllegalStateException("Risposta sottotitoli incompleta");
        return result.path("items");
    }

    private JsonNode track(JsonNode tracks, String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,200}")) throw new IllegalArgumentException("Track ID non valido");
        for (var item : tracks) {
            if (id.equals(item.path("id").asText()) && "serving".equals(item.path("snippet").path("status").asText()))
                return item;
        }
        throw new IllegalArgumentException("Traccia non disponibile o non appartenente al video");
    }

    private String download(String id) {
        return rest.get().uri(DATA + "captions/{id}?tfmt=vtt", id)
                .headers(h -> h.setBearerAuth(tokens.getValidAccessToken()))
                .exchange((req, res) -> {
                    if (!res.getStatusCode().is2xxSuccessful())
                        throw new GoogleApiException(res.getStatusCode().value(), "captions.download", null);
                    byte[] bytes = res.getBody().readNBytes(MAX_DOWNLOAD + 1);
                    if (bytes.length > MAX_DOWNLOAD) throw new IllegalStateException("Traccia oltre il limite di 512 KB");
                    return new String(bytes, StandardCharsets.UTF_8);
                });
    }

    public Object transcript(String videoId, String trackId, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 120) throw new IllegalArgumentException("Offset >= 0 e limit 1–120");
        var source = track(tracks(videoId), trackId);
        var cues = parse(download(trackId));
        if (offset > cues.size()) throw new IllegalArgumentException("Offset oltre il numero di cue");
        int end = Math.min(cues.size(), offset + limit);
        return Map.of("videoId", videoId, "trackId", trackId, "language", source.path("snippet").path("language").asText(),
                "offset", offset, "nextOffset", end, "hasNext", end < cues.size(), "totalCues", cues.size(),
                "cues", cues.subList(offset, end), "note", "Timestamp originali in millisecondi, non inferiti. Completa tutte le pagine.");
    }

    public Preview prepare(String videoId, String trackId, String language, String name, String translatedVtt) {
        if (language == null || !language.matches("[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8}){0,3}"))
            throw new IllegalArgumentException("Lingua BCP-47 non valida");
        if (name == null || name.isBlank() || name.getBytes(StandardCharsets.UTF_8).length > 150)
            throw new IllegalArgumentException("Nome traccia obbligatorio (max 150 byte)");
        if (translatedVtt == null || translatedVtt.getBytes(StandardCharsets.UTF_8).length > MAX_TRANSLATION)
            throw new IllegalArgumentException("VTT tradotto mancante o oltre 32 KB");
        var tracks = tracks(videoId);
        var source = track(tracks, trackId);
        if (language.equalsIgnoreCase(source.path("snippet").path("language").asText()))
            throw new IllegalArgumentException("Lingua di destinazione identica alla traccia sorgente");
        ensureAbsent(tracks, language, name);
        String raw = download(trackId);
        var original = parse(raw);
        var translated = parse(translatedVtt);
        verifyTiming(original, translated);
        String canonical = render(translated);
        if (canonical.getBytes(StandardCharsets.UTF_8).length > MAX_TRANSLATION)
            throw new IllegalArgumentException("VTT normalizzato oltre 32 KB");
        String id = UUID.randomUUID().toString();
        var preview = new Preview(id, videoId, trackId, language, name, translated.size(), canonical,
                "CONFERMO SOTTOTITOLI " + id, "Bozza 30 minuti. Mostra tutto il VTT e ottieni approvazione esplicita. Dry-run: " + dryRun);
        drafts.put(id, new Draft(owner(), digest(raw), preview));
        return preview;
    }

    private static void ensureAbsent(JsonNode tracks, String language, String name) {
        for (var item : tracks) {
            var s = item.path("snippet");
            if (language.equalsIgnoreCase(s.path("language").asText()) && name.equals(s.path("name").asText()))
                throw new IllegalArgumentException("Traccia con lingua e nome già esistente: nessuna sovrascrittura");
        }
    }

    public Preview preview(String id) { return draft(id).preview(); }

    private Draft draft(String id) {
        var d = drafts.getIfPresent(id);
        if (d == null || !owner().equals(d.owner())) throw new IllegalArgumentException("Bozza non trovata o scaduta");
        return d;
    }

    public synchronized Object apply(String id, String confirmation, boolean simulate) throws IOException {
        var d = draft(id);
        var p = d.preview();
        if (!p.confirmation().equals(confirmation)) throw new IllegalArgumentException("Conferma non corrispondente");
        return execute(d,simulate,true);
    }

    public synchronized Draft detachForHub(String id) {
        var d=draft(id);
        if(!drafts.asMap().remove(id,d))throw new IllegalStateException("Bozza non disponibile");
        return d;
    }

    /** Invoked exclusively after the Hub worker has claimed an approved revision. */
    public synchronized Object applyHub(Draft d,boolean simulate) throws IOException {
        if(d==null||!owner().equals(d.owner()))throw new IllegalStateException("Canale cambiato");
        return execute(d,simulate,false);
    }

    private Object execute(Draft d,boolean simulate,boolean transientDraft) throws IOException {
        var p=d.preview();String id=p.id();
        var tracks = tracks(p.videoId());
        track(tracks, p.sourceTrackId());
        ensureAbsent(tracks, p.language(), p.name());
        if (!d.sourceDigest().equals(digest(download(p.sourceTrackId()))))
            throw new IllegalStateException("La traccia sorgente è cambiata: prepara una nuova traduzione");
        if (simulate || dryRun) return Map.of("draftId", id, "status", "DRY_RUN");
        if (!owner().equals(d.owner())) throw new IllegalStateException("Canale cambiato");
        String boundary = "chewbecca_" + UUID.randomUUID().toString().replace("-", "");
        String metadata = json.writeValueAsString(Map.of("snippet", Map.of("videoId", p.videoId(),
                "language", p.language(), "name", p.name(), "isDraft", false)));
        byte[] body = ("--" + boundary + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n" + metadata +
                "\r\n--" + boundary + "\r\nContent-Type: application/octet-stream\r\n\r\n" + p.vtt() +
                "\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
        if (transientDraft && !drafts.asMap().remove(id, d)) throw new IllegalStateException("Bozza già utilizzata o scaduta");
        var result = rest.post().uri("https://www.googleapis.com/upload/youtube/v3/captions?part=snippet&uploadType=multipart")
                .headers(h -> h.setBearerAuth(tokens.getValidAccessToken()))
                .contentType(MediaType.parseMediaType("multipart/related; boundary=" + boundary))
                .body(body).retrieve().onStatus(s -> s.isError(), (req,res) -> {
                    throw new GoogleApiException(res.getStatusCode().value(), "captions.insert", null);
                }).body(JsonNode.class);
        if (result == null || result.path("id").asText("").isBlank())
            throw new IllegalStateException("Upload non confermato: verifica YouTube prima di riprovare");
        return Map.of("draftId", id, "status", "ACCEPTED", "trackId", result.path("id").asText(),
                "processingStatus", result.path("snippet").path("status").asText("UNKNOWN"));
    }

    static List<Cue> parse(String text) {
        String normalized = text.replace("\uFEFF", "").replace("\r\n","\n").replace('\r','\n');
        if (!normalized.startsWith("WEBVTT") || normalized.indexOf('\0') >= 0)
            throw new IllegalArgumentException("Formato WEBVTT richiesto");
        List<Cue> cues = new ArrayList<>();
        long previous = -1;
        for (String block : normalized.split("\\n[ \\t]*\\n")) {
            String[] lines = block.split("\\n", -1);
            if (lines.length == 0 || lines[0].startsWith("WEBVTT") || lines[0].startsWith("NOTE")
                    || lines[0].equals("STYLE") || lines[0].equals("REGION")) continue;
            int idx = lines[0].contains("-->") ? 0 : 1;
            if (idx >= lines.length) continue;
            var matcher = CUE.matcher(lines[idx]);
            if (!matcher.matches()) throw new IllegalArgumentException("Cue VTT non valido");
            long start = millis(matcher.group(1)), end = millis(matcher.group(2));
            if (start < previous || end <= start) throw new IllegalArgumentException("Timestamp VTT non ordinati");
            String content = String.join("\n", Arrays.copyOfRange(lines, idx+1, lines.length)).strip();
            if (content.isBlank() || content.contains("-->")) throw new IllegalArgumentException("Testo cue mancante o non valido");
            cues.add(new Cue(start, end, content));
            previous = start;
        }
        if (cues.isEmpty()) throw new IllegalArgumentException("Nessun cue con timestamp");
        return List.copyOf(cues);
    }

    private static long millis(String value) {
        var m = TIME.matcher(value);
        if (!m.matches()) throw new IllegalArgumentException("Timestamp WEBVTT non valido");
        long h = m.group(1) == null ? 0 : Long.parseLong(m.group(1));
        long min = Long.parseLong(m.group(2)), sec = Long.parseLong(m.group(3));
        if (h > 1000 || min > 59 || sec > 59) throw new IllegalArgumentException("Timestamp fuori intervallo");
        return (h * 3600 + min * 60 + sec) * 1000 + Long.parseLong(m.group(4));
    }

    static void verifyTiming(List<Cue> original, List<Cue> translated) {
        if (original.size() != translated.size()) throw new IllegalArgumentException("Numero di cue differente");
        for (int i = 0; i < original.size(); i++) {
            if (original.get(i).startMs() != translated.get(i).startMs() || original.get(i).endMs() != translated.get(i).endMs())
                throw new IllegalArgumentException("Timestamp differente al cue " + (i+1));
        }
    }

    private static String timestamp(long ms) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d", ms/3600000, ms/60000%60, ms/1000%60, ms%1000);
    }

    static String render(List<Cue> cues) {
        var result = new StringBuilder("WEBVTT\n\n");
        for (var cue : cues) result.append(timestamp(cue.startMs())).append(" --> ").append(timestamp(cue.endMs()))
                .append('\n').append(cue.text()).append("\n\n");
        return result.toString();
    }

    private static String digest(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public record Cue(long startMs, long endMs, String text) {}
    public record Preview(String id, String videoId, String sourceTrackId, String language, String name, int cueCount,
                          String vtt, String confirmation, String note) {}
    public record Draft(String owner, String sourceDigest, Preview preview) {}
}
