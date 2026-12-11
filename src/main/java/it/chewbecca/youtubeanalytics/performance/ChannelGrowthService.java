package it.chewbecca.youtubeanalytics.performance;

import it.chewbecca.youtubeanalytics.client.YouTubeAnalyticsClient;
import it.chewbecca.youtubeanalytics.client.YouTubeDataClient.VideoMetadata;
import it.chewbecca.youtubeanalytics.service.ShortsClassifier;
import it.chewbecca.youtubeanalytics.service.YoutubeCatalogService;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class ChannelGrowthService {
    private static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");
    private static final int CATALOG_CAP = 2000;
    private static final Set<String> STOP = Set.of("star","wars","chewbecca","della","delle","dello","degli",
            "dalla","dalle","dallo","questo","questa","tutti","tutte","tutto","video","saga","storia",
            "vera","come","perche","perché","cosa","quello","quella","episodio","canon","legends");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]{3,}");
    private static final Pattern EXISTING_CHAPTER = Pattern.compile("(?m)^\\s*(?:\\d{1,2}:)?\\d{1,2}:\\d{2}\\s+\\S");
    private final YoutubeCatalogService catalog;
    private final YouTubeAnalyticsClient analytics;
    private final ShortsClassifier classifier;
    private final PerformanceAdvisor advisor;
    private final YouTubeVideoChanges changes;
    private final Clock clock;

    public ChannelGrowthService(YoutubeCatalogService catalog, YouTubeAnalyticsClient analytics,
                                ShortsClassifier classifier, PerformanceAdvisor advisor, YouTubeVideoChanges changes, Clock clock) {
        this.catalog = catalog;
        this.analytics = analytics;
        this.classifier = classifier;
        this.advisor = advisor;
        this.changes = changes;
        this.clock = clock;
    }

    private LocalDate cutoff() { return LocalDate.now(clock.withZone(PACIFIC)).minusDays(3); }

    private Period period(LocalDate from, LocalDate to) {
        LocalDate end = to == null ? cutoff() : to;
        LocalDate start = from == null ? end.minusDays(27) : from;
        if (end.isAfter(cutoff()) || start.isAfter(end) || ChronoUnit.DAYS.between(start, end) > 365)
            throw new IllegalArgumentException("Usa un periodo fino a 366 giorni, concluso almeno tre giorni fa (Pacific).");
        return new Period(start, end);
    }

    private List<VideoMetadata> videos(String format, LocalDate end) {
        if (!Set.of("ALL", "VIDEO", "SHORT").contains(format))
            throw new IllegalArgumentException("Formato non valido");
        var unique = new LinkedHashMap<String, VideoMetadata>();
        for (var v : catalog.videos()) {
            if (v.available() && "public".equals(v.privacyStatus()) && v.publishedAt() != null
                    && !v.publishedAt().atZone(PACIFIC).toLocalDate().isAfter(end)
                    && (format.equals("ALL") || classifier.classify(v).type().name().equals(format))) {
                unique.putIfAbsent(v.videoId(), v);
            }
        }
        if (unique.size() > CATALOG_CAP)
            throw new IllegalStateException("Catalogo oltre 2000 video: restringi il formato prima di interrogare Analytics.");
        return List.copyOf(unique.values());
    }

    private VideoMetadata ownedPublic(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{11}")) throw new IllegalArgumentException("Video ID non valido");
        var video = catalog.video(id);
        if (video == null || !video.available() || !"public".equals(video.privacyStatus()))
            throw new IllegalArgumentException("Video pubblico del canale non trovato");
        return video;
    }

    private static int limit(int n) {
        if (n < 1 || n > 100) throw new IllegalArgumentException("limit deve essere 1–100");
        return n;
    }

    public Object seo(LocalDate from, LocalDate to) {
        var p = period(from, to);
        return advisor.channelMetrics(p.from(), p.to(), List.of("SEARCH_TERMS", "TRAFFIC", "SUGGESTED_VIDEOS", "PLAYLIST_REFERRERS"));
    }

    public Object retention(String id, LocalDate from, LocalDate to) {
        ownedPublic(id);
        var p = period(from, to);
        return advisor.metrics(id, p.from(), p.to(), List.of("RETENTION", "RETENTION_SEGMENTS", "CORE", "TRAFFIC"));
    }

    public Object rank(String metric, String format, LocalDate from, LocalDate to, int n) {
        limit(n);
        if (!Set.of("REVENUE", "RPM", "SUBSCRIBERS", "CONVERSION").contains(metric))
            throw new IllegalArgumentException("Metrica non valida");
        var p = period(from, to);
        var videos = videos(format, p.to());
        var ids = videos.stream().map(VideoMetadata::videoId).toList();
        var performance = analytics.getAllVideoPerformance(ids, p.from(), p.to());
        var monetary = Set.of("REVENUE", "RPM").contains(metric) ? analytics.getAllVideoRevenue(ids, p.from(), p.to(), "EUR")
                : Map.<String, YouTubeAnalyticsClient.RevenueMetrics>of();
        List<RankRow> rows = new ArrayList<>();
        for (var v : videos) {
            var m = performance.get(v.videoId());
            if (m == null || m.views() <= 0) continue;
            String kind = classifier.classify(v).type().name();
            long denominator = "SHORT".equals(kind) ? m.engagedViews() : m.views();
            Double conversion = denominator >= 100 ? 100.0 * m.subscribersGained() / denominator : null;
            var revenue = monetary.get(v.videoId());
            // The existing monetary client fills absent rows with an empty record; never rank them as observed zero.
            Double euros = revenue != null && revenue.views() > 0 ? revenue.estimatedRevenue() : null;
            Double rpm = euros != null && denominator > 0 ? euros * 1000 / denominator : null;
            Double score = switch (metric) {
                case "REVENUE" -> euros;
                case "RPM" -> denominator >= 100 ? rpm : null;
                case "CONVERSION" -> conversion;
                default -> (double) m.subscribersGained();
            };
            if (score != null) rows.add(new RankRow(v.videoId(), v.title(), kind, m.views(), m.engagedViews(),
                    m.subscribersGained(), m.subscribersLost(), conversion, euros, rpm,
                    revenue != null && revenue.monetizedPlaybacks() > 0 ? revenue.playbackBasedCpm() : null,
                    revenue != null && revenue.adImpressions() > 0 ? revenue.adImpressionCpm() : null, score));
        }
        rows.sort(Comparator.comparingDouble(RankRow::score).reversed().thenComparing(RankRow::videoId));
        return Map.of("period", p, "metric", metric, "format", format, "eligibleVideos", videos.size(),
                "rankedVideos", rows.size(), "items", rows.stream().limit(n).toList(),
                "notes", List.of("Valori stimati Analytics; righe mancanti escluse. Copertura delle metriche aggregata non certificata.",
                        "Shorts: engaged views per conversione/RPM; video lunghi: views. Ranking conversione e RPM con almeno 100 visualizzazioni del denominatore. CPM pubblicitari opzionali.",
                        "Ricavi in EUR; non includono necessariamente commissioni Shopping. Nessuna causalità implicita."));
    }

    /** A comparable historical window, including videos that stopped receiving views recently. */
    public Object historicalRevenue(LocalDate end) {
        LocalDate to=end.minusDays(28),from=to.minusDays(55);
        var historical=videos("VIDEO",to).stream()
                .filter(video->!publishedDay(video).isAfter(end.minusYears(1))).toList();
        var ids=historical.stream().map(VideoMetadata::videoId).toList();
        var totals=analytics.getAllVideoRevenue(ids,from,to,"EUR");
        var recent=analytics.advisorViewTotals(ids,end.minusDays(27),end);
        var items=historical.stream().filter(video->{
                    var measured=totals.get(video.videoId());
                    return measured!=null&&measured.views()>0&&measured.estimatedRevenue()>0;
                }).sorted(Comparator.comparingDouble((VideoMetadata video)->{
                    var measured=totals.get(video.videoId());
                    long current=recent.getOrDefault(video.videoId(),0L);
                    double loss=Math.max(0,1.0-2.0*current/measured.views());
                    return measured.estimatedRevenue()*loss;
                }).reversed().thenComparing(VideoMetadata::videoId)).limit(12)
                .map(video->{
                    var measured=totals.get(video.videoId());
                    var row=new LinkedHashMap<String,Object>();
                    row.put("videoId",video.videoId());
                    row.put("title",video.title());
                    row.put("historicalViews",measured.views());
                    row.put("historicalRevenueEur",measured.estimatedRevenue());
                    row.put("recentViews",recent.get(video.videoId()));
                    return row;
                }).toList();
        return Map.of("from",from,"to",to,"recentFrom",end.minusDays(27),"recentTo",end,
                "catalogSize",historical.size(),"items",items);
    }

    /** Unbiased page of observed long-video conversion inputs, not a top-ranked sample. */
    public Object topicInputs(LocalDate from,LocalDate to,int page,int size){
        if(page<0||page>100||size<1||size>100)throw new IllegalArgumentException("Pagina non valida");
        var p=period(from,to);
        var all=videos("VIDEO",p.to()).stream().sorted(Comparator.comparing(VideoMetadata::videoId)).toList();
        var slice=all.stream().skip((long)page*size).limit(size).toList();
        var performance=analytics.getAllVideoPerformance(slice.stream().map(VideoMetadata::videoId).toList(),p.from(),p.to());
        var rows=new ArrayList<Map<String,Object>>();
        for(var v:slice){
            var m=performance.get(v.videoId());
            if(m==null||m.views()<=0)continue;
            rows.add(Map.of("videoId",v.videoId(),"title",v.title(),"publishedAt",v.publishedAt().toString(),"views",m.views(),"subscribersGained",m.subscribersGained()));
        }
        return Map.of("period",p,"eligibleVideos",all.size(),"scanned",slice.size(),"observed",rows.size(),
            "items",rows,"page",page,"hasNext",(long)(page+1)*size<all.size(),"note","Video lunghi pubblici con views positive; righe mancanti/zero escluse. Aggrega per un solo tema a video con somma iscritti / somma views * 1000, mai media dei rapporti.");
    }

    public Object evergreen(String format, LocalDate to, int n) {
        limit(n);
        var recent = period(to == null ? null : to.minusDays(27), to);
        var earlier = new Period(recent.from().minusDays(28), recent.from().minusDays(1));
        var old = videos(format, recent.to()).stream()
                .filter(v -> !v.publishedAt().atZone(PACIFIC).toLocalDate().isAfter(recent.to().minusDays(90)))
                .toList();
        var ids = old.stream().map(VideoMetadata::videoId).toList();
        var current = analytics.advisorViewTotals(ids, recent.from(), recent.to());
        var previous = analytics.advisorViewTotals(ids, earlier.from(), earlier.to());
        var rows = new ArrayList<EvergreenRow>();
        for (var v : old) {
            Long now = current.get(v.videoId()), before = previous.get(v.videoId());
            if (now == null || before == null || now < 100 || now <= before) continue;
            rows.add(new EvergreenRow(v.videoId(), v.title(), before, now, now - before,
                    before > 0 ? 100.0 * (now - before) / before : null));
        }
        rows.sort(Comparator.comparingLong(EvergreenRow::increase).reversed().thenComparing(EvergreenRow::videoId));
        return Map.of("recent", recent, "previous", earlier, "eligibleVideos", old.size(),
                "pairedRows", old.stream().filter(v -> current.containsKey(v.videoId()) && previous.containsKey(v.videoId())).count(),
                "items", rows.stream().limit(n).toList(),
                "notes", List.of("Video pubblici di almeno 90 giorni; crescita assoluta, almeno 100 views recenti; righe assenti escluse.",
                        "Controlla CTR, sorgenti e interventi recenti prima di proporre modifiche."));
    }

    static Set<String> keywords(String title, List<String> tags) {
        var words = new LinkedHashSet<String>();
        var input = Objects.toString(title, "") + " " + String.join(" ", tags == null ? List.of() : tags);
        var matcher = WORD.matcher(input.toLowerCase(Locale.ROOT));
        while (matcher.find()) if (!STOP.contains(matcher.group())) words.add(matcher.group());
        return words;
    }

    public Object related(String id, int n) {
        limit(n);
        var target = ownedPublic(id);
        var targetWords = keywords(target.title(), target.tags());
        List<RelatedRow> rows = new ArrayList<>();
        for (var v : videos("VIDEO", LocalDate.now(clock.withZone(PACIFIC)))) {
            if (v.videoId().equals(id)) continue;
            var common = new TreeSet<>(keywords(v.title(), v.tags()));
            common.retainAll(targetWords);
            if (!common.isEmpty()) rows.add(new RelatedRow(v.videoId(), v.title(), v.youtubeUrl(), List.copyOf(common)));
        }
        rows.sort(Comparator.comparingInt((RelatedRow r) -> r.common().size()).reversed().thenComparing(RelatedRow::videoId));
        return Map.of("videoId", id, "title", target.title(), "description", Objects.toString(target.description(), ""),
                "items", rows.stream().limit(n).toList(), "note", "Candidati lessicali, non conferma di pertinenza narrativa: verifica il contenuto.");
    }

    public record RelaunchCandidate(String sourceId, String destinationId, String destinationTitle,
                                    long sourceViews, Long destinationViews, List<String> common,
                                    LocalDate from, LocalDate to) {}

    /** Use catalog metadata first. One batched Analytics request, with no transcripts or per-video lookups. */
    public List<RelaunchCandidate> relaunchCandidates(Set<String> busySources) {
        LocalDate end = cutoff();
        LocalDate from = end.minusDays(27);
        var catalog = videos("VIDEO", end);
        var sources = catalog.stream()
                .filter(video -> !busySources.contains(video.videoId()))
                .filter(video -> {
                    var day = publishedDay(video);
                    return !day.isBefore(end.minusDays(21)) && !day.isAfter(end.minusDays(2));
                })
                .sorted(Comparator.comparing(VideoMetadata::publishedAt).reversed().thenComparing(VideoMetadata::videoId))
                .limit(12).toList();
        var destinations = catalog.stream().filter(video -> !publishedDay(video).isAfter(end.minusYears(1)))
                .map(video -> new RelaunchTitle(video, titleTerms(video.title()))).toList();
        var shortlist = new ArrayList<RelaunchPair>();
        var ids = new LinkedHashSet<String>();
        for (var source : sources) {
            var terms = titleTerms(source.title());
            var pairs = destinations.stream()
                    .filter(destination -> !Objects.toString(source.description(), "").contains(destination.video().videoId()))
                    .filter(destination -> !conflictingContinuity(source.title(), destination.video().title()))
                    .map(destination -> new RelaunchPair(source, destination.video(), terms.stream()
                            .filter(destination.terms()::contains).sorted().toList()))
                    .filter(pair -> pair.common().size() >= 2 || pair.common().contains("ordine66"))
                    .sorted(Comparator.<RelaunchPair>comparingInt(pair -> pair.common().size()).reversed()
                            .thenComparing(pair -> pair.destination().videoId()))
                    .limit(4).toList();
            for (var pair : pairs) {
                shortlist.add(pair);
                ids.add(pair.source().videoId());
                ids.add(pair.destination().videoId());
            }
        }
        if (ids.isEmpty()) return List.of();
        var views = analytics.advisorViewTotals(List.copyOf(ids), from, end);
        return shortlist.stream()
                .filter(pair -> views.getOrDefault(pair.source().videoId(), 0L) >= 40)
                .sorted(Comparator.<RelaunchPair>comparingDouble(pair ->
                        pair.common().size() * Math.log1p(views.get(pair.source().videoId()))).reversed()
                        .thenComparing(pair -> pair.source().videoId())
                        .thenComparing(pair -> pair.destination().videoId()))
                .map(pair -> new RelaunchCandidate(pair.source().videoId(), pair.destination().videoId(),
                        pair.destination().title(), views.get(pair.source().videoId()), views.get(pair.destination().videoId()),
                        pair.common(), from, end)).toList();
    }

    private record RelaunchTitle(VideoMetadata video, Set<String> terms) {}
    private record RelaunchPair(VideoMetadata source, VideoMetadata destination, List<String> common) {}

    private static LocalDate publishedDay(VideoMetadata video) {
        return video.publishedAt().atZone(PACIFIC).toLocalDate();
    }

    static Set<String> titleTerms(String title) {
        var terms = keywords(Objects.toString(title, "").replaceAll("(?iu)\\bordine\\s+66\\b", "ordine66"), List.of());
        terms.removeAll(Set.of("jedi", "sith", "impero", "galattico", "galattica", "lato", "oscuro", "forza",
                "sono", "erano", "fatto", "tutta", "migliori", "verità", "dopo", "prima", "senza", "contro"));
        terms.removeIf(term -> term.chars().allMatch(Character::isDigit));
        return terms;
    }

    private static boolean conflictingContinuity(String first, String second) {
        Set<String> a = continuity(first), b = continuity(second);
        return a.size() == 1 && b.size() == 1 && !a.equals(b);
    }

    private static Set<String> continuity(String title) {
        var matches = Pattern.compile("(?iu)\\b(canon|legends)\\b").matcher(Objects.toString(title, ""));
        var terms = new HashSet<String>();
        while (matches.find()) terms.add(matches.group().toLowerCase(Locale.ROOT));
        return terms;
    }

    public Object playlistSuggestions(String playlistId, List<String> topics, int n, GrowthChannelChanges playlistChanges) {
        limit(n);
        if (topics.isEmpty() || topics.size() > 10 || topics.stream().anyMatch(t -> t == null || t.isBlank() || t.length() > 100))
            throw new IllegalArgumentException("Indica da 1 a 10 argomenti specifici della playlist");
        var target = new TreeSet<String>();
        for (String topic : topics) target.addAll(keywords(topic,List.of()));
        if (target.isEmpty()) throw new IllegalArgumentException("Argomenti troppo generici");
        var existing = new HashSet<String>();
        String pageToken = null;
        for (int page = 0; page < 40; page++) {
            var result = playlistChanges.playlistItems(playlistId,pageToken);
            for (var item : result.path("items")) {
                String id = item.path("snippet").path("resourceId").path("videoId").asText("");
                if (!id.isBlank()) existing.add(id);
            }
            pageToken = result.path("nextPageToken").asText(null);
            if (pageToken == null || pageToken.isBlank()) break;
        }
        if (pageToken != null && !pageToken.isBlank()) throw new IllegalStateException("Playlist oltre il limite di 2000 elementi");
        var rows = new ArrayList<RelatedRow>();
        for (var v : videos("VIDEO", LocalDate.now(clock.withZone(PACIFIC)))) {
            if (existing.contains(v.videoId())) continue;
            var common = new TreeSet<>(keywords(v.title(),v.tags()));
            common.retainAll(target);
            if (!common.isEmpty()) rows.add(new RelatedRow(v.videoId(),v.title(),v.youtubeUrl(),List.copyOf(common)));
        }
        rows.sort(Comparator.comparingInt((RelatedRow r) -> r.common().size()).reversed().thenComparing(RelatedRow::videoId));
        return Map.of("playlistId",playlistId,"topics",topics,"alreadyPresent",existing.size(),"candidates",rows.size(),
                "items",rows.stream().limit(n).toList(),"note","Corrispondenze lessicali, non conferma editoriale. Verifica e prepara ogni aggiunta.");
    }

    public Object prepareLinks(String id, List<String> relatedIds, List<Affiliate> affiliates, VideoOptimizationService edits) {
        var target = ownedPublic(id);
        if (relatedIds.size() > 5 || affiliates.size() > 5 || relatedIds.isEmpty() && affiliates.isEmpty())
            throw new IllegalArgumentException("Indica da 1 a 5 video correlati e/o prodotti verificati");
        String base = changes.read(advisor.channel(), id).value("DESCRIPTION");
        StringBuilder addition = new StringBuilder();
        if (!relatedIds.isEmpty()) {
            addition.append("\n\nApprofondimenti sul canale:\n");
            for (String relatedId : new LinkedHashSet<>(relatedIds)) {
                if (id.equals(relatedId)) throw new IllegalArgumentException("Non inserire il video stesso");
                var v = ownedPublic(relatedId);
                if (!base.contains(v.youtubeUrl())) addition.append(v.title().replaceAll("[\\r\\n]+"," ")).append(" — ").append(v.youtubeUrl()).append('\n');
                else throw new IllegalArgumentException("Link video già presente: " + relatedId);
            }
        }
        if (!affiliates.isEmpty()) {
            addition.append("\n\nProdotti citati nel video (link affiliati):\nIn qualità di Affiliato Amazon ricevo un guadagno dagli acquisti idonei.\n");
            var seen = new HashSet<String>();
            for (var a : affiliates) {
                validateAffiliate(a);
                if (!seen.add(a.url()) || base.contains(a.url())) throw new IllegalArgumentException("Link duplicato");
                addition.append(a.name()).append(" — ").append(a.url()).append('\n');
            }
        }
        return edits.prepareDescription(id, "Collegamenti editoriali e/o prodotti verificati dall'utente", base,
                checkedDescription(base + addition));
    }

    static void validateAffiliate(Affiliate a) {
        if (a.name() == null || a.name().isBlank() || a.name().length() > 200 || a.name().matches("(?s).*[\\r\\n].*")
                || a.url() == null || a.url().length() > 1000)
            throw new IllegalArgumentException("Nome/link prodotto non valido");
        URI uri;
        try { uri = URI.create(a.url()); }
        catch (IllegalArgumentException ex) { throw new IllegalArgumentException("URL prodotto non valido"); }
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null || uri.getPort() != -1
                || !Set.of("amazon.it", "www.amazon.it", "amzn.to").contains(uri.getHost().toLowerCase(Locale.ROOT)))
            throw new IllegalArgumentException("Usa soltanto URL HTTPS Amazon.it o amzn.to forniti/verificati dal titolare");
    }

    public Object prepareChapters(String id, List<Chapter> chapters, VideoOptimizationService edits) {
        var video = ownedPublic(id);
        if (!"VIDEO".equals(classifier.classify(video).type().name()))
            throw new IllegalArgumentException("Capitoli destinati ai video lunghi");
        String base = changes.read(advisor.channel(), id).value("DESCRIPTION");
        if (EXISTING_CHAPTER.matcher(base).find()) throw new IllegalStateException("Capitoli già presenti: usa una revisione descrizione esplicita");
        return edits.prepareDescription(id, "Capitoli con timestamp verificati dall'utente", base,
                checkedDescription(base + "\n\nCapitoli:\n" + chapterLines(chapters, video.durationSeconds())));
    }

    static String chapterLines(List<Chapter> chapters, long duration) {
        if (chapters.size() < 3 || chapters.size() > 100 || chapters.getFirst().seconds() != 0)
            throw new IllegalArgumentException("Servono almeno 3 capitoli, iniziando da 0:00");
        long previous = -10;
        StringBuilder result = new StringBuilder();
        for (var c : chapters) {
            if (c.seconds() < 0 || c.seconds() > duration - 10 || c.seconds() - previous < 10
                    || c.title() == null || c.title().isBlank() || c.title().length() > 150 || c.title().matches("(?s).*[\\r\\n].*"))
                throw new IllegalArgumentException("Capitoli ordinati, titoli su una riga e durata minima 10 secondi");
            long s = c.seconds();
            result.append(s >= 3600 ? "%d:%02d:%02d".formatted(s/3600, (s%3600)/60, s%60)
                    : "%d:%02d".formatted(s/60, s%60)).append(' ').append(c.title()).append('\n');
            previous = s;
        }
        return result.toString().stripTrailing();
    }

    private static String checkedDescription(String description) {
        if (description.getBytes(StandardCharsets.UTF_8).length > 5000)
            throw new IllegalArgumentException("Descrizione oltre il limite di 5000 byte; non troncata");
        return description;
    }

    public record Period(LocalDate from, LocalDate to) {}
    public record RankRow(String videoId, String title, String format, long views, long engagedViews, long subscribersGained,
                          long subscribersLost, Double conversionPercent, Double revenueEur, Double rpmEur, Double playbackCpmEur, Double impressionCpmEur, double score) {}
    public record EvergreenRow(String videoId, String title, long previousViews, long recentViews, long increase, Double increasePercent) {}
    public record RelatedRow(String videoId, String title, String url, List<String> common) {}
    public record Affiliate(String name, String url) {}
    public record Chapter(long seconds, String title) {}
}
