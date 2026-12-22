package it.chewbecca.youtubeanalytics.performance;

import it.chewbecca.youtubeanalytics.api.model.ContentType;
import it.chewbecca.youtubeanalytics.client.YouTubeAnalyticsClient;
import it.chewbecca.youtubeanalytics.client.YouTubeDataClient;
import it.chewbecca.youtubeanalytics.oauth.GoogleAccessTokenService;
import it.chewbecca.youtubeanalytics.service.ShortsClassifier;
import it.chewbecca.youtubeanalytics.service.YoutubeCatalogService;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static it.chewbecca.youtubeanalytics.client.YouTubeDataClient.VideoMetadata;

@Service
public class PerformanceAdvisor {
    static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");
    private static final Set<String> STOP = Set.of("della", "delle", "dello", "nella", "tutti", "saga", "shorts",
            "star", "wars", "chewbecca", "come", "cosa", "storia", "questo", "dentro", "esploriamo");
    private final YouTubeAnalyticsClient analytics;
    private final YouTubeDataClient data;
    private final YoutubeCatalogService catalog;
    private final GoogleAccessTokenService tokens;
    private final ShortsClassifier formats;
    private final ReachRepository reach;
    private final AdvisorMetrics advisorMetrics;
    private final Clock clock;

    public PerformanceAdvisor(YouTubeAnalyticsClient analytics, YouTubeDataClient data, YoutubeCatalogService catalog,
                              GoogleAccessTokenService tokens, ShortsClassifier formats, ReachRepository reach,
                              AdvisorMetrics advisorMetrics, Clock clock) {
        this.analytics = analytics;
        this.data = data;
        this.catalog = catalog;
        this.tokens = tokens;
        this.formats = formats;
        this.reach = reach;
        this.advisorMetrics = advisorMetrics;
        this.clock = clock;
    }

    public Detail metrics(String id, LocalDate from, LocalDate to, List<String> sections) {
        var video = owned(id);
        var range = window(video, from, to);
        return new Detail(view(video), range, advisorMetrics.read(channel(), video, format(video), range, sections),
                AdvisorMetrics.NOTES);
    }

    public ChannelDetail channelMetrics(LocalDate from, LocalDate to, List<String> sections) {
        LocalDate end = to == null ? LocalDate.now(clock.withZone(PACIFIC)) : to;
        var range = valid(from == null ? end.minusDays(27) : from, end);
        String owner = channel();
        return new ChannelDetail(owner, range, advisorMetrics.read(owner, null, null, range, sections), AdvisorMetrics.NOTES);
    }

    public Benchmark benchmark(String id, int ageDays) {
        var video = owned(id);
        if (!List.of(1, 2, 7, 28).contains(ageDays)) throw new IllegalArgumentException("Finestra ammessa: 1, 2, 7 o 28 giorni");
        return benchmark(video, ageDays, catalog.videos());
    }

    private Benchmark benchmark(VideoMetadata video, int ageDays, List<VideoMetadata> candidates) {
        var targetWindow = age(video, ageDays);
        if (targetWindow.to().isAfter(lastConservativeDay())) {
            return new Benchmark(ageDays, targetWindow, "INSUFFICIENT_DATA", List.of(), Map.of(), null,
                    "La finestra dal giorno di pubblicazione è ancora incompleta o nel ritardo di elaborazione.");
        }
        var target = sample(video, targetWindow, true);
        String owner = channel();
        var possible = candidates.stream().filter(v -> eligible(v, owner) && !v.videoId().equals(video.videoId())
                        && formats.classify(v).type() == formats.classify(video).type()
                        && v.publishedAt().isBefore(video.publishedAt())
                        && !age(v, ageDays).to().isAfter(lastConservativeDay())
                        && v.durationSeconds() >= video.durationSeconds() * 0.55
                        && v.durationSeconds() <= video.durationSeconds() * 1.85)
                .sorted(Comparator.comparingDouble((VideoMetadata candidate) -> match(video, candidate)).reversed())
                .limit(8).toList();
        var base = new ArrayList<Sample>();
        for (var candidate : possible) {
            var row = sample(candidate, age(candidate, ageDays), true);
            if (row.views() != null) base.add(new Sample(row.video(), row.views(), row.watchMinutes(),
                    row.averageViewPercentage(), row.impressions(), row.ctr(), row.at30(), row.at60(),
                    row.subscriberConversion(), row.mainTraffic(), null, row.engagedViews(), row.at3(), row.at10(),
                    row.averageViewDurationSeconds()));
        }
        var sameTraffic = target.mainTraffic() == null ? List.<Sample>of() : base.stream()
                .filter(row -> target.mainTraffic().equals(row.mainTraffic())).toList();
        var cohort = sameTraffic.size() >= 3 ? sameTraffic : List.copyOf(base);
        Map<String, Distribution> benchmarks = new LinkedHashMap<>();
        distribution(cohort, Sample::views, "views", benchmarks);
        distribution(cohort, Sample::impressions, "impressions", benchmarks);
        distribution(cohort, Sample::ctr, "ctr", benchmarks);
        distribution(cohort, Sample::watchMinutes, "watchMinutes", benchmarks);
        distribution(cohort, Sample::at3, "at3", benchmarks);
        distribution(cohort, Sample::at10, "at10", benchmarks);
        distribution(cohort, Sample::at30, "at30", benchmarks);
        distribution(cohort, Sample::at60, "at60", benchmarks);
        distribution(cohort, Sample::subscriberConversion, "subscriberConversion", benchmarks);
        distribution(cohort, Sample::engagedViews, "engagedViews", benchmarks);
        distribution(cohort, Sample::averageViewDurationSeconds, "averageViewDurationSeconds", benchmarks);
        distribution(cohort, Sample::averageViewPercentage, "averageViewPercentage", benchmarks);
        String confidence = cohort.size() >= 6 && sameTraffic.size() >= 3 ? "MEDIUM"
                : cohort.size() >= 3 ? "LOW" : "INSUFFICIENT_DATA";
        return new Benchmark(ageDays, targetWindow, confidence, cohort, benchmarks, target,
                "Giorni di calendario Pacific dalla pubblicazione, non finestre orarie esatte. Selezione per formato, durata, termini di titolo/tag, serie, recenza e stagione. Sorgente prevalente allineata quando almeno tre video la condividono.");
    }

    public Diagnosis analyze(String id, int ageDays) {
        var benchmark = benchmark(id, ageDays);
        var target = benchmark.target();
        var hypotheses = new ArrayList<Hypothesis>();
        var stats = benchmark.percentiles();
        if (target != null && benchmark.peers().size() >= 3) {
            if (above(target.impressions(), stats.get("impressions"), .5) && below(target.ctr(), stats.get("ctr"))) {
                hypotheses.add(new Hypothesis("A", "HIGH", "Valuta titolo, copertina e pubblico raggiunto insieme.",
                        evidence(target, stats, "impressions", "ctr"), benchmark.confidence()));
            }
            if (above(target.ctr(), stats.get("ctr"), .5) && below(target.at30(), stats.get("at30"))) {
                hypotheses.add(new Hypothesis("B", "HIGH", "Verifica la promessa editoriale e i primi 30 secondi.",
                        evidence(target, stats, "ctr", "at30"), benchmark.confidence()));
            }
            if (above(target.ctr(), stats.get("ctr"), .5) && above(target.at30(), stats.get("at30"), .5)
                    && below(target.impressions(), stats.get("impressions"))) {
                hypotheses.add(new Hypothesis("C", "MEDIUM", "Esamina distribuzione, sorgenti e interesse per il tema.",
                        evidence(target, stats, "ctr", "at30", "impressions"), benchmark.confidence()));
            }
            if (above(target.at30(), stats.get("at30"), .5) && target.retention() != null
                    && target.retention().largestDrop() != null && target.retention().largestDrop().fromSeconds() >= 30
                    && standsOut(target.retention())) {
                hypotheses.add(new Hypothesis("D", "MEDIUM", "Rivedi il segmento di abbandono per i prossimi montaggi.",
                        Map.of("at30", target.at30(), "segment", target.retention().largestDrop()), "LOW"));
            }
            if ("SHORT".equals(target.video().format()) && below(target.at3(), stats.get("at3"))
                    && below(target.averageViewPercentage(), stats.get("averageViewPercentage"))) {
                hypotheses.add(new Hypothesis("SHORT_HOOK", "HIGH",
                        "Controlla l'apertura e il ritmo nei primi secondi dello Short.",
                        evidence(target, stats, "at3", "averageViewPercentage"), benchmark.confidence()));
            }
            if (above(target.views(), stats.get("views"), .5)
                    && below(target.subscriberConversion(), stats.get("subscriberConversion"))) {
                hypotheses.add(new Hypothesis("E", "MEDIUM", "Valuta invito all'iscrizione, coerenza della serie e schermate finali.",
                        evidence(target, stats, "views", "subscriberConversion"), benchmark.confidence()));
            }
        }
        return new Diagnosis(view(owned(id)), benchmark, hypotheses, hypotheses.isEmpty()
                ? "Nessuna ipotesi supportata dai confronti disponibili." : "Ipotesi osservative da verificare con il contesto.");
    }

    public Audit audit(String kind, LocalDate from, LocalDate to, int page, int limit, Set<String> cooling) {
        if (!List.of("VIDEO", "SHORT").contains(kind) || page < 1 || limit < 1 || limit > 35) {
            throw new IllegalArgumentException("Formato VIDEO o SHORT, pagina positiva, limite da 1 a 35");
        }
        Window range = valid(from, to);
        String owner = channel();
        var inventory = catalog.videos();
        var videos = inventory.stream().filter(v -> eligible(v, owner) && !published(v).isBefore(range.from())
                && !published(v).isAfter(range.to()) && format(v).equals(kind)).toList();
        var ids = videos.stream().map(VideoMetadata::videoId).toList();
        LocalDate actualEnd = range.to().isAfter(lastConservativeDay()) ? lastConservativeDay() : range.to();
        var current = actualEnd.isBefore(range.from()) ? Map.<String, Long>of()
                : analytics.advisorViewTotals(ids, range.from(), actualEnd);
        LocalDate recentStart = actualEnd.minusDays(6);
        var recent = recentStart.isBefore(range.from()) ? current : analytics.advisorViewTotals(ids, recentStart, actualEnd);
        var earlier = recentStart.minusDays(7).isBefore(range.from()) ? Map.<String, Long>of()
                : analytics.advisorViewTotals(ids, recentStart.minusDays(7), recentStart.minusDays(1));
        var comparable = inventory.stream().filter(v -> eligible(v, owner) && format(v).equals(kind)
                && !published(v).plusDays(6).isAfter(lastConservativeDay()))
                .sorted(Comparator.comparing(VideoMetadata::publishedAt).reversed()).limit(250).toList();
        Map<String, ReachRepository.Reach> firstWeek = new HashMap<>();
        for (var v : comparable) firstWeek.put(v.videoId(), reach.reach(owner, v.videoId(), published(v), published(v).plusDays(6)));
        var ranked = videos.stream().map(v -> {
            var metrics = current.get(v.videoId());
            var latest = recent.get(v.videoId());
            var observed = firstWeek.get(v.videoId());
            var peerCtRs = comparable.stream().filter(candidate -> !candidate.videoId().equals(v.videoId())
                            && candidate.durationSeconds() >= v.durationSeconds() * .55
                            && candidate.durationSeconds() <= v.durationSeconds() * 1.85)
                    .sorted(Comparator.comparingDouble((VideoMetadata candidate) -> match(v, candidate)).reversed())
                    .map(candidate -> firstWeek.get(candidate.videoId()))
                    .filter(r -> r.ctr() != null && "AVAILABLE".equals(r.ctrAvailability()))
                    .limit(12).map(ReachRepository.Reach::ctr).sorted().toList();
            double score = 0;
            boolean comparableData = observed != null && "AVAILABLE".equals(observed.ctrAvailability()) && peerCtRs.size() >= 3;
            Double median = peerCtRs.size() >= 3 ? percentile(peerCtRs, .5) : null;
            Double p25 = peerCtRs.size() >= 3 ? percentile(peerCtRs, .25) : null;
            if (comparableData && observed.ctr() < median) {
                long previousViews = earlier.getOrDefault(v.videoId(), 0L);
                long recentViews = latest == null ? 0 : latest;
                double trendFactor = latest != null && previousViews > 0 && recentViews < previousViews
                        ? 1 + .2 * (1 - (double) recentViews / previousViews) : 1;
                score = Math.log1p(observed.impressions()) * (median - observed.ctr())
                        * Math.min(1, peerCtRs.size() / 8.0) * trendFactor;
            }
            boolean inCooldown = cooling.contains(v.videoId());
            return new Ranked(view(v), inCooldown ? 0 : score, peerCtRs.size(), median, p25, observed == null
                    ? null : observed.impressions(), observed == null ? null : observed.ctr(),
                    metrics, latest, earlier.get(v.videoId()),
                    inCooldown ? "COOLDOWN" : comparableData ? "REVIEW" : "INSUFFICIENT_DATA");
        }).sorted(Comparator.comparingDouble(Ranked::priorityScore).reversed().thenComparing(
                Ranked::periodViews, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(row -> row.video().videoId())).toList();
        var offset = (page - 1L) * limit;
        return new Audit(range, actualEnd.isBefore(range.from()) ? null : actualEnd, kind,
                ranked.size(), page, offset + limit < ranked.size(), ranked.stream()
                .skip(offset).limit(limit).toList(),
                "Priorità di approfondimento basata sull'opportunità di CTR nella prima settimana, copertura, campione e cooldown. Le visualizzazioni recenti danno contesto e ordinamento secondario.");
    }

    /** Current editorial opportunities, independent of publication-year and first-week reach retention. */
    public Map<String,Object> editorialDiscovery(LocalDate through,Set<String> cooling) {
        return editorialDiscovery(through,cooling,rows->{});
    }

    public Map<String,Object> editorialDiscovery(LocalDate through,Set<String> cooling,java.util.function.Consumer<List<Map<String,Object>>> inventorySink) {
        LocalDate end=through.isAfter(lastConservativeDay())?lastConservativeDay():through;
        LocalDate start=end.minusDays(6),priorEnd=start.minusDays(1),priorStart=priorEnd.minusDays(6);
        String owner=channel();
        var unique=new LinkedHashMap<String,VideoMetadata>();
        for(var video:catalog.videos())if(eligible(video,owner)&&"VIDEO".equals(format(video))&&!published(video).isAfter(end))
            unique.putIfAbsent(video.videoId(),video);
        var inventory=List.copyOf(unique.values());
        var ids=List.copyOf(unique.keySet());
        var recent=analytics.advisorViewTotals(ids,start,end);
        var previous=analytics.advisorViewTotals(ids,priorStart,priorEnd);
        // Persist only compact data; the existing report remains bounded.
        var candidatesForQueue=new ArrayList<Map<String,Object>>();
        for(var video:inventory) {
            var row=new LinkedHashMap<String,Object>();
            row.put("targetId",video.videoId());
            row.put("title",video.title());
            row.put("publishedAt",video.publishedAt().toString());
            row.put("recentViews",recent.get(video.videoId()));
            row.put("previousViews",previous.get(video.videoId()));
            row.put("from",start.toString());row.put("to",end.toString());
            row.put("previousFrom",priorStart.toString());row.put("previousTo",priorEnd.toString());
            row.put("cooldown",cooling.contains(video.videoId()));
            row.put("priority",editorialPriority(video,end,recent,previous));
            candidatesForQueue.add(row);
        }
        inventorySink.accept(candidatesForQueue);
        var chosen=new ArrayList<VideoMetadata>();
        // A separate rotating selection gives dormant videos a place even with zero recent traffic.
        for(int group=0;group<4;group++){
            final int cohort=group;
            var pool=inventory.stream().filter(v->cohort(v,end)==cohort&&!cooling.contains(v.videoId())).toList();
            int rankedLimit=cohort<2?8:4;
            chosen.addAll(pool.stream()
                    .sorted(Comparator.comparingDouble((VideoMetadata v)->editorialPriority(v,end,recent,previous)).reversed()
                            .thenComparing(VideoMetadata::publishedAt,Comparator.reverseOrder()))
                    .limit(rankedLimit).toList());
        }
        var historic = inventory.stream().filter(v->cohort(v,end)==3)
                .sorted(Comparator.comparing(VideoMetadata::publishedAt).thenComparing(VideoMetadata::videoId)).toList();
        var historicalRotation = new ArrayList<Map<String,Object>>();
        if (!historic.isEmpty()) {
            int offset=Math.floorMod(Math.floorDiv(end.toEpochDay(),7)*12,historic.size());
            for(int i=0;i<Math.min(12,historic.size());i++) {
                var video=historic.get((offset+i)%historic.size());
                if(!cooling.contains(video.videoId())) {
                    var item=new LinkedHashMap<String,Object>();
                    item.put("video",view(video));
                    item.put("recentViews",recent.get(video.videoId()));
                    item.put("previousViews",previous.get(video.videoId()));
                    historicalRotation.add(item);
                }
            }
        }
        var reachData=new HashMap<String,ReachRepository.Reach>();
        for(var v:chosen) {
            var from=published(v).isAfter(start)?published(v):start;
            reachData.put(v.videoId(),reach.reach(owner,v.videoId(),from,end));
        }
        var groups=new ArrayList<Map<String,Object>>();
        for(int group=0;group<4;group++){
            final int cohort=group;
            var candidates=new ArrayList<Map<String,Object>>();
            for(var v:chosen) {
                if(cohort(v,end)!=cohort)continue;
                String id=v.videoId();
                Long views=recent.get(id),prior=previous.get(id);
                var actual=reachData.get(id);
                var peers=chosen.stream().filter(p->cohort(p,end)==cohort&&!p.videoId().equals(id)
                                &&p.durationSeconds()>=v.durationSeconds()*.55&&p.durationSeconds()<=v.durationSeconds()*1.85)
                        .map(p->reachData.get(p.videoId())).filter(p->"AVAILABLE".equals(p.ctrAvailability())&&p.impressions()!=null&&p.impressions()>=500)
                        .map(ReachRepository.Reach::ctr).filter(Objects::nonNull).sorted().toList();
                Double median=peers.size()>=3?percentile(peers,.5):null;
                boolean measured=cohort!=0&&"AVAILABLE".equals(actual.ctrAvailability())&&actual.impressions()!=null
                        &&actual.impressions()>=500&&median!=null&&actual.ctr()!=null&&actual.ctr()<median*.8;
                boolean comparable= !published(v).isAfter(priorStart)&&views!=null&&prior!=null&&prior>=25;
                boolean decline=comparable&&views<prior*.75;
                var row=new LinkedHashMap<String,Object>();
                row.put("video",view(v));row.put("videoId",id);row.put("title",v.title());
                row.put("publishedAt",v.publishedAt().toString());
                row.put("cohort",cohort==0?"NEW":cohort==1?"RECENT":cohort==2?"MATURING":"EVERGREEN");
                row.put("recentViews",views);row.put("previousViews",comparable?prior:null);
                row.put("impressions",actual.impressions());row.put("ctr",actual.ctr());
                row.put("ctrAvailability",actual.ctrAvailability());row.put("benchmarkCtrMedian",median);row.put("peerCount",peers.size());
                row.put("from",actual.from());row.put("to",end);
                row.put("evidenceType",measured?"CTR_OPPORTUNITY":cohort==0?"NEW_VIDEO":decline?"VIEWS_DECLINE":"EDITORIAL_REVIEW");
                row.put("reason",measured?"CTR recente inferiore di almeno il 20% rispetto al campione comparabile.":cohort==0
                        ?"Video appena pubblicato: controlla leggibilità e coerenza, senza modifiche premature."
                        :decline?"Calo di visualizzazioni nelle due settimane complete. Il CTR può essere assente: non dimostra un problema di copertina."
                        :"Valuta contenuto, storico e domanda attuale prima di proporre il rilancio.");
                
                candidates.add(row);
            }
            candidates.sort(Comparator.comparingInt((Map<String,Object> r)->"CTR_OPPORTUNITY".equals(r.get("evidenceType"))?0:"VIEWS_DECLINE".equals(r.get("evidenceType"))?1:2));
            groups.add(Map.of("cohort",cohort==0?"NEW":cohort==1?"RECENT":cohort==2?"MATURING":"EVERGREEN",
                    "items",candidates.stream().limit(5).toList()));
        }
        return Map.of("groups",groups,"auditCoverage",inventory.size(),"shortlisted",chosen.size(),
                "historicalRotation",historicalRotation,"historicalInventory",historic.size(),
                "from",start,"to",end,"note","Il catalogo storico parte da un anno e include i video senza traffico. I dati mancanti non sono zero.");
    }

    private int cohort(VideoMetadata video,LocalDate day){
        long age=ChronoUnit.DAYS.between(published(video),day);
        return age<14?0:age<90?1:published(video).isAfter(day.minusYears(1))?2:3;
    }
    private double editorialPriority(VideoMetadata v,LocalDate end,Map<String,Long> recent,Map<String,Long> previous){
        long views=recent.getOrDefault(v.videoId(),0L),before=previous.getOrDefault(v.videoId(),0L);
        if(cohort(v,end)==0)return ChronoUnit.DAYS.between(end.minusDays(14),published(v))*100+Math.log1p(views);
        // Prefer actionable current traffic and meaningful loss in a comparable window.
        return Math.log1p(Math.max(views,before))+Math.max(0,before-views)/(double)Math.max(1,before)*2;
    }

    public List<WeeklyLeader> leaders(LocalDate from, LocalDate to, int limit) {
        LocalDate end = to.isAfter(lastConservativeDay()) ? lastConservativeDay() : to;
        if (end.isBefore(from)) return List.of();
        String owner = channel();
        var candidates = catalog.videos().stream()
                .filter(video -> eligible(video, owner) && !published(video).isAfter(end)).toList();
        var views = analytics.advisorViewTotals(candidates.stream().map(VideoMetadata::videoId).toList(), from, end);
        return candidates.stream().filter(video -> views.containsKey(video.videoId()))
                .map(video -> new WeeklyLeader(view(video), views.get(video.videoId()), new Window(from, end)))
                .sorted(Comparator.comparingLong(WeeklyLeader::views).reversed())
                .limit(limit).toList();
    }

    public ComparisonSnapshot snapshot(String id, Window window) {
        var video = owned(id);
        return new ComparisonSnapshot(window, clock.instant(), sample(video, window, false));
    }

    private Sample sample(VideoMetadata video, Window window, boolean extended) {
        String id = video.videoId();
        var reports = rows(id, window, "CORE");
        var core = reports.isEmpty() ? Map.<String, Object>of() : reports.getFirst();
        var engagement = extended ? rows(id, window, "ENGAGEMENT") : List.<Map<String, Object>>of();
        var impressions = reach.reach(channel(), id, window.from(), window.to());
        var ret = advisorMetrics.optional(window, () -> {
            var rr = rows(id, window, "RETENTION");
            return rr.isEmpty() ? List.of() : retention(rr, video.durationSeconds());
        });
        Retention retention = ret.data() instanceof Retention value ? value : null;
        String traffic = extended ? analytics.getTrafficSources(id, window.from(), window.to()).stream()
                .max(Comparator.comparingLong(YouTubeAnalyticsClient.BreakdownMetric::views))
                .map(YouTubeAnalyticsClient.BreakdownMetric::dimensionValue).orElse(null) : null;
        Double views = number(core, "views");
        Double subs = engagement.isEmpty() ? null : number(engagement.getFirst(), "subscribersGained");
        Double engaged = null;
        if (extended && "SHORT".equals(format(video))) {
            var result = advisorMetrics.optional(window, () -> rows(id, window, "ENGAGED_VIEWS"));
            if (result.data() instanceof List<?> list && !list.isEmpty() && list.getFirst() instanceof Map<?, ?> map
                    && map.get("engagedViews") instanceof Number measured) engaged = measured.doubleValue();
        }
        return new Sample(view(video), views, number(core, "estimatedMinutesWatched"),
                number(core, "averageViewPercentage"),
                "AVAILABLE".equals(impressions.availability()) ? impressions.impressions() : null,
                "AVAILABLE".equals(impressions.ctrAvailability()) ? impressions.ctr() : null,
                retention == null ? null : retention.at30(), retention == null ? null : retention.at60(),
                subs == null || views == null || views <= 0 ? null : subs / views, traffic, retention, engaged,
                retention == null ? null : retention.at3(), retention == null ? null : retention.at10(),
                number(core, "averageViewDuration"));
    }

    private List<Map<String, Object>> rows(String id, Window window, String report) {
        return analytics.advisorRows(id, window.from(), window.to(), report);
    }

    static Retention retention(List<Map<String, Object>> rows, long duration) {
        List<Segment> points = rows.stream().filter(row -> number(row, "elapsedVideoTimeRatio") != null)
                .map(row -> new Segment(number(row, "elapsedVideoTimeRatio") * duration,
                        number(row, "audienceWatchRatio"), number(row, "relativeRetentionPerformance")))
                .sorted(Comparator.comparingDouble(Segment::seconds)).toList();
        Drop largest = null;
        for (int i = 0; i + 1 < points.size(); i++) {
            var left = points.get(i);
            var right = points.get(i + 1);
            if (left.watchRatio() == null || right.watchRatio() == null) continue;
            double delta = left.watchRatio() - right.watchRatio();
            if (delta > 0 && (largest == null || delta > largest.drop())) {
                largest = new Drop(left.seconds(), right.seconds(), delta);
            }
        }
        return new Retention(at(points, duration, 30), at(points, duration, 60), largest,
                points.stream().filter(p -> p.watchRatio() != null && p.watchRatio() > 1)
                        .sorted(Comparator.comparingDouble(Segment::watchRatio).reversed()).limit(5).toList(), points,
                at(points, duration, 3), at(points, duration, 10));
    }

    private static boolean standsOut(Retention retention) {
        var dropSizes = new ArrayList<Double>();
        for (int i = 1; i < retention.curve().size(); i++) {
            var previous = retention.curve().get(i - 1).watchRatio();
            var next = retention.curve().get(i).watchRatio();
            if (previous != null && next != null && previous > next) dropSizes.add(previous - next);
        }
        dropSizes.sort(Comparator.naturalOrder());
        return dropSizes.size() >= 5 && retention.largestDrop().drop() > 2 * percentile(dropSizes, .75);
    }

    private static Double at(List<Segment> points, long duration, int seconds) {
        if (seconds >= duration) return null;
        return points.stream().filter(segment -> Math.abs(segment.seconds() - seconds) <= duration * .011
                        && segment.watchRatio() != null)
                .min(Comparator.comparingDouble(segment -> Math.abs(segment.seconds() - seconds)))
                .map(Segment::watchRatio).orElse(null);
    }

    private static boolean below(Number target, Distribution stats) {
        return target != null && stats != null && stats.sample() >= 3 && target.doubleValue() < stats.p25();
    }

    private static boolean above(Number target, Distribution stats, double percentile) {
        if (target == null || stats == null || stats.sample() < 3) return false;
        return target.doubleValue() >= (percentile == .5 ? stats.median() : stats.p75());
    }

    private static Map<String, Object> evidence(Sample target, Map<String, Distribution> stats, String... fields) {
        Map<String, Object> output = new LinkedHashMap<>();
        for (String field : fields) {
            Number observed = switch (field) {
                case "impressions" -> target.impressions();
                case "ctr" -> target.ctr();
                case "at3" -> target.at3();
                case "at30" -> target.at30();
                case "averageViewPercentage" -> target.averageViewPercentage();
                case "subscriberConversion" -> target.subscriberConversion();
                default -> target.views();
            };
            output.put(field, Map.of("video", observed, "benchmark", stats.get(field)));
        }
        return output;
    }

    private static void distribution(List<Sample> sample, java.util.function.Function<Sample, Number> fetch,
                                     String name, Map<String, Distribution> result) {
        var numbers = sample.stream().map(fetch).filter(Objects::nonNull).map(Number::doubleValue).sorted().toList();
        if (!numbers.isEmpty()) result.put(name, new Distribution(numbers.size(), percentile(numbers, .25),
                percentile(numbers, .5), percentile(numbers, .75)));
    }

    static double percentile(List<Double> sorted, double fraction) {
        double index = fraction * (sorted.size() - 1);
        int left = (int) index;
        return sorted.get(left) + (index - left) * (sorted.get((int) Math.ceil(index)) - sorted.get(left));
    }

    private double match(VideoMetadata target, VideoMetadata candidate) {
        var terms = tokens(target);
        var other = tokens(candidate);
        long overlap = terms.stream().filter(other::contains).count();
        double similarity = 4.0 * overlap / Math.max(1, terms.size() + other.size() - overlap);
        double duration = Math.abs(Math.log((double) target.durationSeconds() / candidate.durationSeconds()));
        long months = Math.abs(ChronoUnit.MONTHS.between(published(target), published(candidate)));
        int monthGap = Math.abs(published(target).getMonthValue() - published(candidate).getMonthValue());
        return similarity - duration - Math.min(24, months) * .03
                - Math.min(monthGap, 12 - monthGap) * .06
                + (editorial(target).equals(editorial(candidate)) ? .8 : 0);
    }

    private static String editorial(VideoMetadata video) {
        String title = video.title().toLowerCase(Locale.ROOT);
        if (title.contains("esplor") || title.contains("tour")) return "TOUR";
        if (title.contains("confront") || title.contains(" versus ")) return "CONFRONTO";
        if (title.contains("battaglia") || title.contains("guerra")) return "BATTAGLIA";
        if (title.contains("lo sapevi") || title.contains("curiosit")) return "CURIOSITA";
        return "STORIA_O_ALTRO";
    }

    private static Set<String> tokens(VideoMetadata video) {
        String source = video.title() + " " + String.join(" ", video.tags());
        String plain = Normalizer.normalize(source, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        var result = new HashSet<String>();
        for (String word : plain.split("[^a-z0-9]+")) {
            if (word.length() >= 4 && !STOP.contains(word)) result.add(word);
        }
        return result;
    }

    /** Read the title only after validating channel ownership. */
    public String ownedTitle(String id) { return owned(id).title(); }

    public Instant ownedScheduledPublication(String id) { return owned(id).scheduledPublishAt(); }

    VideoMetadata owned(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{11}")) throw new IllegalArgumentException("ID video non valido");
        var video = data.getVideo(id);
        if (video == null || !channel().equals(video.channelId())) throw new IllegalArgumentException("Video del canale non trovato");
        return video;
    }

    public String channel() { return tokens.requireCredential().getChannelId(); }

    LocalDate lastConservativeDay() { return LocalDate.now(clock.withZone(PACIFIC)).minusDays(3); }

    private static boolean eligible(VideoMetadata video, String owner) {
        return video.available() && owner.equals(video.channelId()) && video.publishedAt() != null
                && video.durationSeconds() > 0 && video.scheduledPublishAt() == null
                && !"private".equals(video.privacyStatus());
    }

    private LocalDate published(VideoMetadata video) { return video.publishedAt().atZone(PACIFIC).toLocalDate(); }

    private Window age(VideoMetadata video, int days) {
        if (video.publishedAt() == null || video.scheduledPublishAt() != null || "private".equals(video.privacyStatus())) {
            throw new IllegalArgumentException("Confronto per età disponibile per video pubblicati");
        }
        LocalDate day = published(video);
        return new Window(day, day.plusDays(days - 1L));
    }

    private Window window(VideoMetadata video, LocalDate from, LocalDate to) {
        LocalDate end = to == null ? LocalDate.now(clock.withZone(PACIFIC)) : to;
        LocalDate start = from == null ? end.minusDays(27) : from;
        if (from == null && video.publishedAt() != null && published(video).isAfter(start)
                && !published(video).isAfter(end)) start = published(video);
        return valid(start, end);
    }

    private Window valid(LocalDate from, LocalDate to) {
        if (from == null || to == null || from.isAfter(to) || from.plusDays(365).isBefore(to)
                || to.isAfter(LocalDate.now(clock.withZone(PACIFIC)))) {
            throw new IllegalArgumentException("Fornisci date valide, intervallo massimo 366 giorni e nessuna data futura");
        }
        return new Window(from, to);
    }

    String format(VideoMetadata video) {
        return formats.classify(video).type() == ContentType.SHORT ? "SHORT" : "VIDEO";
    }

    private VideoView view(VideoMetadata video) {
        var classification = formats.classify(video);
        return new VideoView(video.videoId(), video.title(), video.thumbnailUrl(), format(video),
                classification.confidence(), video.durationSeconds(), video.publishedAt(), editorial(video));
    }

    private static Double number(Map<String, Object> row, String key) {
        return row.get(key) instanceof Number number ? number.doubleValue() : null;
    }

    public record Window(LocalDate from, LocalDate to) {}
    public record VideoView(String videoId, String title, String thumbnailUrl, String format,
                            String formatConfidence, long durationSeconds, Instant publishedAt, String editorialType) {}
    public record Observation(String source, Window requestedPeriod, Instant fetchedAt, LocalDate lastObservedDay,
                              String availability, Object data) {}
    public record Detail(VideoView video, Window period, Map<String, Observation> metrics, List<String> notes) {}
    public record ChannelDetail(String channelId, Window period, Map<String, Observation> metrics, List<String> notes) {}
    public record Segment(double seconds, Double watchRatio, Double relativeRetention) {}
    public record Drop(double fromSeconds, double toSeconds, double drop) {}
    public record Retention(Double at30, Double at60, Drop largestDrop, List<Segment> replayed, List<Segment> curve,
                            Double at3, Double at10) {}
    public record Sample(VideoView video, Double views, Double watchMinutes, Double averageViewPercentage, Long impressions,
                         Double ctr, Double at30, Double at60, Double subscriberConversion, String mainTraffic, Retention retention,
                         Double engagedViews, Double at3, Double at10, Double averageViewDurationSeconds) {}
    public record Distribution(int sample, double p25, double median, double p75) {}
    public record Benchmark(int ageDays, Window targetPeriod, String confidence, List<Sample> peers,
                            Map<String, Distribution> percentiles, Sample target, String method) {}
    public record Hypothesis(String code, String priority, String action, Map<String, Object> evidence, String confidence) {}
    public record Diagnosis(VideoView video, Benchmark benchmark, List<Hypothesis> hypotheses, String note) {}
    public record Ranked(VideoView video, double priorityScore, int peerCount, Double benchmarkCtrMedian,
                         Double benchmarkCtrP25, Long firstWeekImpressions, Double firstWeekCtr,
                         Long periodViews, Long recentViews, Long precedingWeekViews, String evidence) {}
    public record Audit(Window publicationPeriod, LocalDate conservativeViewsThrough, String format,
                        int total, int page, boolean hasNext,
                        List<Ranked> videos, String method) {}
    public record WeeklyLeader(VideoView video, long views, Window period) {}
    public record ComparisonSnapshot(Window period, Instant fetchedAt, Sample sample) {}
}
