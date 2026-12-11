package it.chewbecca.youtubeanalytics.performance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import it.chewbecca.youtubeanalytics.client.GoogleApiException;
import it.chewbecca.youtubeanalytics.client.YouTubeStudioClient;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import it.chewbecca.youtubeanalytics.thumbnail.ThumbnailService;
import it.chewbecca.youtubeanalytics.thumbnail.YouTubeThumbnailClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static it.chewbecca.youtubeanalytics.performance.PerformanceAdvisor.Window;
import static it.chewbecca.youtubeanalytics.performance.VideoOptimizationRepository.Draft;

@Service
public class VideoOptimizationService {
    private static final Logger log = LoggerFactory.getLogger(VideoOptimizationService.class);
    private static final List<String> CHOICES = List.of("A", "B", "C");
    private final VideoOptimizationRepository repository;
    private final PerformanceAdvisor advisor;
    private final YouTubeVideoChanges changes;
    private final ThumbnailService thumbnailContext;
    private final YouTubeThumbnailClient thumbnails;
    private final GoogleAccessTokenService tokens;
    private final ObjectMapper json;
    private final Clock clock;
    private final MeterRegistry meters;
    private final boolean dryRun;

    public VideoOptimizationService(VideoOptimizationRepository repository, PerformanceAdvisor advisor,
                                    YouTubeVideoChanges changes, ThumbnailService thumbnailContext,
                                    YouTubeThumbnailClient thumbnails, GoogleAccessTokenService tokens,
                                    ObjectMapper json, Clock clock, MeterRegistry meters,
                                    @Value("${app.performance.dry-run:true}") boolean dryRun) {
        this.repository = repository;
        this.advisor = advisor;
        this.changes = changes;
        this.thumbnailContext = thumbnailContext;
        this.thumbnails = thumbnails;
        this.tokens = tokens;
        this.json = json;
        this.clock = clock;
        this.meters = meters;
        this.dryRun = dryRun;
    }

    public Object context(String id, boolean withCaption) {
        var video = advisor.owned(id);
        if (advisor.format(video).equals("VIDEO")) return thumbnailContext.context(id, withCaption);
        return Map.of("videoId", id, "title", video.title(), "description", video.description(),
                "thumbnail", "Usa le opzioni di modifica della miniatura Shorts messe a disposizione da YouTube.");
    }

    /** Hub proposals must allow fourteen complete days after any applied change to this video. */
    public boolean hubCooldown(String videoId) {
        return repository.applied(advisor.channel(),clock.instant().minus(Duration.ofDays(14))).stream()
                .anyMatch(v->v.videoId().equals(videoId));
    }

    public Preview prepare(String videoId, String action, String reason, List<String> options, List<byte[]> images) {
        return prepare(videoId, action, reason, options, images, null, Map.of());
    }

    Preview prepareDescription(String videoId, String reason, String expectedPrevious, String proposed) {
        return prepare(videoId, "DESCRIPTION", reason, List.of(proposed), List.of(), Objects.requireNonNull(expectedPrevious), Map.of());
    }

    /** Hub stores compressed images in its own transactional PostgreSQL table; H2 retains only hashes. */
    public Preview prepareHubThumbnail(String videoId,String reason,Map<String,byte[]> images) {
        if(!"public".equals(thumbnailContext.context(videoId,false).video().visibility()))
            throw new IllegalArgumentException("Video pubblico richiesto");
        if(images.isEmpty()||!CHOICES.containsAll(images.keySet())
                ||images.values().stream().anyMatch(i->i==null||i.length==0||i.length>400000))
            throw new IllegalArgumentException("Allega da una a tre copertine A/B/C in JPEG entro 400 KB ciascuna");
        Map<String,String> hashes=new LinkedHashMap<>();
        for(String choice:CHOICES) {
            if(images.containsKey(choice))hashes.put(choice,"SHA-256 "+hash(images.get(choice)));
        }
        if(new java.util.HashSet<>(hashes.values()).size()!=hashes.size())
            throw new IllegalArgumentException("Le copertine devono essere distinte");
        return prepare(videoId,"THUMBNAIL",reason,List.copyOf(hashes.values()),List.of(),null,hashes);
    }
    private Preview prepare(String videoId, String action, String reason, List<String> options, List<byte[]> images,
                            String expectedPrevious, Map<String,String> hubImages) {
        if (!List.of("TITLE", "DESCRIPTION", "THUMBNAIL").contains(action) || reason == null || reason.isBlank()
                || reason.length() > 2000) throw new IllegalArgumentException("Indica un intervento e una motivazione valida");
        var video = advisor.owned(videoId);
        if (action.equals("THUMBNAIL")) {
            if (!advisor.format(video).equals("VIDEO")) throw new IllegalArgumentException("Miniature caricate solo per video lunghi");
            thumbnailContext.context(videoId, false);
            if (hubImages.isEmpty()) {
                if (images.size() != 3 || images.stream().map(VideoOptimizationService::hash).distinct().count() != 3)
                    throw new IllegalArgumentException("Allega tre copertine diverse");
                options = images.stream().map(image -> "SHA-256 " + hash(image)).toList();
            }
        } else {
            int count = action.equals("TITLE") ? 3 : 1;
            int length = action.equals("TITLE") ? 100 : 5000;
            if (options.size() != count || options.stream().distinct().count() != count
                    || options.stream().anyMatch(value -> value.isBlank() || value.contains("<") || value.contains(">")
                    || (action.equals("TITLE") ? value.codePointCount(0, value.length())
                    : value.getBytes(StandardCharsets.UTF_8).length) > length)) {
                throw new IllegalArgumentException("Fornisci tre titoli diversi da 1 a 100 caratteri o una descrizione entro 5000 byte");
            }
        }
        String channel = advisor.channel();
        var current = changes.read(channel, videoId);
        String previous = current.value(action);
        if (expectedPrevious != null && !expectedPrevious.equals(previous)) {
            throw new IllegalStateException("Descrizione modificata durante la preparazione: rileggi e riprova");
        }
        if (options.contains(previous)) throw new IllegalArgumentException("Le alternative devono cambiare il valore attuale");
        var draft = repository.create(new Draft(UUID.randomUUID().toString(), channel, videoId, action,
                "READY", 1, reason, previous, null, clock.instant(), null, null, encode(hubImages.isEmpty()?options:hubImages)), images);
        return preview(draft);
    }

    public Preview preview(String id) { return preview(repository.draft(advisor.channel(), id)); }

    public ApplyResult apply(String id, int revision, String choice, String confirmation, boolean simulate) {
        return applySelection(id, revision, choice, confirmation, simulate, null,null);
    }

    /** Internal scheduler only: caller must verify a persisted, authenticated dashboard approval. Never an MCP tool. */
    public ApplyResult applyDashboardApproved(String id, int revision, String choice, String exactValue, boolean simulate) {
        return applySelection(id, revision, choice, null, simulate, Objects.requireNonNull(exactValue),null);
    }

    /** Internal approved Hub execution only. The exact selected bytes must match the persisted hash. */
    public ApplyResult applyDashboardThumbnail(String id,int revision,String choice,String exactValue,byte[] image,boolean simulate) {
        if(image==null||image.length==0||image.length>400000||!("SHA-256 "+hash(image)).equals(exactValue))
            throw new IllegalArgumentException("Immagine diversa dall’approvazione");
        return applySelection(id,revision,choice,null,simulate,exactValue,image);
    }
    private ApplyResult applySelection(String id, int revision, String choice, String confirmation, boolean simulate, String approvedValue,byte[] hubImage) {
        String owner = advisor.channel();
        var draft = repository.draft(owner, id);
        var encodedOptions = decode(draft.options());
        boolean thumbnail = "THUMBNAIL".equals(draft.action());
        int index = choice == null ? -1 : CHOICES.indexOf(choice);
        String selected = thumbnail ? thumbnailOptions(encodedOptions).get(choice)
                : index >= 0 && index < encodedOptions.size() ? encodedOptions.get(index).asText() : null;
        if (revision != draft.revision() || selected == null
                || (thumbnail && hubImage == null && (encodedOptions.isObject() || encodedOptions.size() == 1))
                || (approvedValue == null && !confirmation(draft, choice).equals(confirmation))) {
            throw new IllegalArgumentException("Conferma la lettera e la revisione mostrate per questo intervento");
        }
        if (approvedValue != null && (!(hubImage==null?List.of("TITLE","DESCRIPTION").contains(draft.action()):"THUMBNAIL".equals(draft.action())) || !approvedValue.equals(selected))) {
            throw new IllegalStateException("Dashboard approval does not match the exact textual proposal");
        }
        boolean simulation = simulate || dryRun;
        if (draft.state().equals("APPLIED")) {
            if (!Objects.equals(draft.applied(), selected)) throw new IllegalStateException("È stata applicata un'altra opzione");
            return result(draft, "ALREADY_APPLIED", simulation);
        }
        if (List.of("UNKNOWN", "APPLYING").contains(draft.state())) {
            if (!draft.action().equals("THUMBNAIL") && Objects.equals(selected, draft.applied())
                    && selected.equals(changes.read(owner, draft.videoId()).value(draft.action()))) {
                if (!simulation) repository.finish(draft, "APPLIED", selected, draft.appliedAt(), null, true);
                return result(draft, simulation ? "WOULD_RECONCILE" : "RECONCILED", simulation);
            }
            return result(draft, "UNKNOWN_REQUIRES_REVIEW", simulation);
        }
        if (!draft.state().equals("READY")) return result(draft, draft.state(), simulation);
        var current = changes.read(owner, draft.videoId());
        if (!Objects.equals(current.value(draft.action()), draft.previous())) return result(draft, "STALE", simulation);
        if (approvedValue != null ? hubCooldown(draft.videoId()) : repository.applied(owner, clock.instant().minus(Duration.ofDays(7))).stream()
                .anyMatch(v -> v.videoId().equals(draft.videoId()) && v.action().equals(draft.action()))) {
            return result(draft, "COOLDOWN", simulation);
        }
        if (simulation) return result(draft, "WOULD_APPLY", true);
        if (draft.action().equals("THUMBNAIL")) tokens.requireUploadScope();
        else tokens.requireForceSslScope();

        var now = clock.instant();
        if (!repository.claim(draft, selected, now)) return result(draft, "OTHER_CHANGE_PENDING", false);
        boolean attempted = false;
        try {
            LocalDate day = advisor.lastConservativeDay();
            var baseline = advisor.snapshot(draft.videoId(), new Window(day.minusDays(27), day));
            repository.baseline(draft, encode(baseline));
            current = changes.read(owner, draft.videoId());
            if (!Objects.equals(current.value(draft.action()), draft.previous())) {
                repository.finish(draft, "STALE", null, null, null, true);
                return result(draft, "STALE", false);
            }
            if (draft.action().equals("THUMBNAIL")) {
                var image = hubImage==null?repository.image(id, choice):hubImage;
                attempted = true;
                thumbnails.setThumbnail(draft.videoId(), image);
            } else {
                attempted = true;
                changes.update(draft.videoId(), current, draft.action(), selected);
            }
            repository.finish(draft, "APPLIED", selected, clock.instant(), null, true);
            return result(draft, "APPLIED", false);
        } catch (RuntimeException error) {
            boolean uncertain = attempted && YouTubeStudioClient.uncertain(error);
            repository.finish(draft, uncertain ? "UNKNOWN" : "READY", uncertain ? selected : null,
                    uncertain ? now : null, null, !uncertain);
            log.warn("video_optimization id={} action={} outcome={} exception={}", id, draft.action(),
                    uncertain ? "UNKNOWN" : "FAILED", error.getClass().getSimpleName());
            if (!uncertain) throw error;
            return result(draft, "UNKNOWN_REQUIRES_REVIEW", false);
        }
    }

    public List<HistoryRow> history(String videoId) {
        advisor.owned(videoId);
        return repository.history(advisor.channel(), videoId).stream().map(draft ->
                new HistoryRow(preview(draft), draft.appliedAt(), draft.applied(),
                        draft.beforeMetrics() == null ? null : decode(draft.beforeMetrics()),
                        repository.evaluations(draft.id()).stream().map(this::decode).toList())).toList();
    }

    public List<VideoOptimizationRepository.EditorialMemory> editorialHistory(String videoId) {
        return repository.editorialHistory(advisor.channel(), videoId);
    }

    public void recordEditorialNote(String id, String note) {
        if (note == null || note.isBlank() || note.length() > 2000) {
            throw new IllegalArgumentException("La nota editoriale deve contenere da 1 a 2000 caratteri");
        }
        String owner = advisor.channel();
        var draft = repository.draft(owner, id);
        advisor.owned(draft.videoId());
        repository.saveEditorialNote(owner, id, note.strip(), clock.instant());
    }

    public RecentReview reviewRecent(int page, int limit, boolean refresh) {
        if (page < 1 || limit < 1 || limit > 10) throw new IllegalArgumentException("Usa page >= 1 e limit da 1 a 10");
        Instant cutoff = clock.instant().minus(Duration.ofDays(30));
        // Include older changes when testing whether the before window was affected.
        var applied = repository.applied(advisor.channel(), cutoff.minus(Duration.ofDays(30)));
        var groups = new LinkedHashMap<ChangeDay, List<Draft>>();
        for (var draft : applied) {
            var key = new ChangeDay(draft.videoId(), reportingDay(draft.appliedAt()));
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(draft);
        }
        var recent = groups.entrySet().stream().filter(group -> !group.getValue().getFirst().appliedAt().isBefore(cutoff))
                .toList();
        long offset = (page - 1L) * limit;
        var reviews = recent.stream().skip(offset).limit(limit)
                .map(group -> review(group.getKey(), group.getValue(), applied, refresh)).toList();
        return new RecentReview(cutoff, page, recent.size(), offset + limit < recent.size(), reviews,
                "Confronti osservativi. Le modifiche dello stesso video nello stesso giorno sono valutate insieme.");
    }

    private InterventionReview review(ChangeDay key, List<Draft> group, List<Draft> applied, boolean refresh) {
        var changes = group.stream().sorted(Comparator.comparing(Draft::appliedAt).thenComparing(Draft::id))
                .map(draft -> new Change(draft.id(), draft.action(), draft.reason(), draft.appliedAt())).toList();
        int days = List.of(28, 14, 7).stream()
                .filter(window -> !key.date().plusDays(window).isAfter(advisor.lastConservativeDay()))
                .findFirst().orElse(7);
        var before = new Window(key.date().minusDays(days), key.date().minusDays(1));
        var after = new Window(key.date().plusDays(1), key.date().plusDays(days));
        var overlap = applied.stream().filter(draft -> draft.videoId().equals(key.videoId()))
                .filter(draft -> {
                    var day = reportingDay(draft.appliedAt());
                    return !day.equals(key.date()) && !day.isBefore(before.from()) && !day.isAfter(after.to());
                }).map(Draft::id).toList();
        Evaluation evaluation;
        try {
            evaluation = evaluate(group.getFirst().id(), days, refresh);
        } catch (GoogleApiException error) {
            if (error.getStatusCode() != 404) throw error;
            evaluation = new Evaluation(group.getFirst().id(), days, "VIDEO_UNAVAILABLE", before, after, null, null);
        } catch (IllegalArgumentException unavailable) {
            evaluation = new Evaluation(group.getFirst().id(), days, "VIDEO_UNAVAILABLE", before, after, null, null);
        }
        return new InterventionReview(key.videoId(), key.date(), changes, overlap, evaluation);
    }

    private static LocalDate reportingDay(Instant value) {
        return value.atZone(PerformanceAdvisor.PACIFIC).toLocalDate();
    }

    public synchronized Evaluation evaluate(String id, int days, boolean refresh) {
        if (!List.of(7, 14, 28).contains(days)) throw new IllegalArgumentException("Finestre ammesse: 7, 14 o 28 giorni");
        var draft = repository.draft(advisor.channel(), id);
        if (!"APPLIED".equals(draft.state())) throw new IllegalArgumentException("Serve un intervento applicato");
        LocalDate change = reportingDay(draft.appliedAt());
        var after = new Window(change.plusDays(1), change.plusDays(days));
        var before = new Window(change.minusDays(days), change.minusDays(1));
        if (after.to().isAfter(advisor.lastConservativeDay())) {
            return new Evaluation(id, days, "WAITING_FOR_DATA", before, after, null, null);
        }
        if (!refresh) {
            for (String payload : repository.evaluations(id)) {
                var node = decode(payload);
                if (node.path("days").asInt() == days) return new Evaluation(id, days, node.path("status").asText(),
                        before, after, node.path("previous"), node.path("subsequent"));
            }
        }
        var previous = advisor.snapshot(draft.videoId(), before);
        var subsequent = advisor.snapshot(draft.videoId(), after);
        var evaluation = new Evaluation(id, days, previous.sample().views() == null || subsequent.sample().views() == null
                ? "INSUFFICIENT_DATA" : "OBSERVATIONAL", before, after, previous, subsequent);
        repository.saveEvaluation(id, days, clock.instant(), encode(evaluation));
        return evaluation;
    }

    public List<Evaluation> dueEvaluations(boolean refresh) {
        return repository.applied(advisor.channel(), clock.instant().minus(Duration.ofDays(42))).stream().limit(10)
                .flatMap(draft -> List.of(7, 14, 28).stream().map(days -> evaluate(draft.id(), days, refresh))).toList();
    }

    public Set<String> cooling() {
        return repository.pendingOrCooling(advisor.channel(), clock.instant().minus(Duration.ofDays(14)));
    }

    private Preview preview(Draft draft) {
        var options = decode(draft.options());
        boolean thumbnail = "THUMBNAIL".equals(draft.action());
        Map<String,String> labelled = thumbnail ? thumbnailOptions(options) : Map.of();
        var content = new ArrayList<String>();
        if (thumbnail) content.addAll(labelled.values());
        else options.elements().forEachRemaining(node -> content.add(node.asText()));
        var choices = thumbnail ? labelled.keySet() : CHOICES.subList(0, content.size());
        var confirmations = choices.stream().map(choice -> confirmation(draft, choice)).toList();
        return new Preview(draft.id(), draft.videoId(), draft.action(), draft.revision(), draft.state(),
                draft.reason(), draft.previous(), content, confirmations, labelled);
    }

    public static Map<String,String> thumbnailOptions(JsonNode options) {
        Map<String,String> labelled = new LinkedHashMap<>();
        for (String choice : CHOICES) {
            JsonNode value = options.isObject() ? options.path(choice)
                    : options.path(thumbnailOptionIndex(options.size(),choice));
            if (value.isTextual() && !value.asText().isBlank()) labelled.put(choice,value.asText());
        }
        return labelled;
    }

    public static int thumbnailOptionIndex(int optionCount, String choice) {
        return switch (optionCount) {
            case 1 -> "C".equals(choice) ? 0 : -1;
            case 3 -> choice == null ? -1 : CHOICES.indexOf(choice);
            default -> -1;
        };
    }

    private ApplyResult result(Draft draft, String status, boolean simulate) {
        meters.counter("chewbecca.performance.optimization", "outcome", status).increment();
        return new ApplyResult(draft.id(), draft.videoId(), draft.action(), status, simulate);
    }

    private static String confirmation(Draft draft, String choice) {
        return "CONFERMO " + draft.action() + " " + draft.id() + " REV " + draft.revision() + " " + choice;
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Dati della proposta non serializzabili", error); }
    }

    private JsonNode decode(String text) {
        try { return json.readTree(text); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Dati della proposta non leggibili", error); }
    }

    private static String hash(byte[] data) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }

    private record ChangeDay(String videoId, LocalDate date) {}
    public record Change(String id, String action, String reason, Instant appliedAt) {}
    public record InterventionReview(String videoId, LocalDate date, List<Change> changes,
                                     List<String> overlappingChangeIds, Evaluation comparison) {}
    public record RecentReview(Instant from, int page, int total, boolean hasNext, List<InterventionReview> items,
                               String interpretation) {}

    public record Preview(String id, String videoId, String action, int revision, String status, String reason,
                          String previous, List<String> options, List<String> confirmations, Map<String,String> thumbnailOptions) {}
    public record ApplyResult(String id, String videoId, String action, String status, boolean dryRun) {}
    public record Evaluation(String id, int days, String status, Window before, Window after,
                             Object previous, Object subsequent) {}
    public record HistoryRow(Preview draft, java.time.Instant changeAt, String newValue, JsonNode beforeMetrics,
                             List<JsonNode> evaluations) {}
}
