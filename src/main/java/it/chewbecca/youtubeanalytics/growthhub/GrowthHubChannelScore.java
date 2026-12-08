package it.chewbecca.youtubeanalytics.growthhub;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.chewbecca.youtubeanalytics.client.YouTubeStudioClient;
import it.chewbecca.youtubeanalytics.performance.PerformanceAdvisor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.time.*;
import java.util.*;

@Service
@ConditionalOnProperty(name="app.growth-hub.enabled",havingValue="true")
public class GrowthHubChannelScore {
    static final String VERSION="SUBSCRIBER_NORMALIZED_V2";
    private static final ZoneId PACIFIC=ZoneId.of("America/Los_Angeles");
    private final PerformanceAdvisor advisor;
    private final GrowthHubStore store;
    private final ObjectMapper json;
    private final Clock clock;
    private final YouTubeStudioClient youtube;
    public GrowthHubChannelScore(PerformanceAdvisor advisor,GrowthHubStore store,ObjectMapper json,Clock clock,YouTubeStudioClient youtube) {
        this.advisor=advisor;this.store=store;this.json=json;this.clock=clock;this.youtube=youtube;
    }

    /** At most one startup refresh and a bounded periodic refresh, using the existing worker. */
    public void refreshIfNeeded() {
        var existing=store.channelScore();
        if(VERSION.equals(existing.path("version").asText())&&advisor.channel().equals(existing.path("channelId").asText())) {
            try {
                if(Instant.parse(existing.path("updatedAt").asText()).plus(Duration.ofDays(2)).isAfter(clock.instant()))return;
            }catch(RuntimeException ignored){}
        }
        refresh(LocalDate.now(clock.withZone(PACIFIC)).minusDays(3));
    }

    public void refresh(LocalDate through) {
        // Exactly 365 days in each window: no extra leap-day exposure.
        LocalDate recentFrom=through.minusDays(364);
        LocalDate previousTo=recentFrom.minusDays(1);
        LocalDate previousFrom=previousTo.minusDays(364);
        var sections=List.of("CORE","ENGAGEMENT","MONETARY","ENGAGEMENT_DAILY");
        var earlier=advisor.channelMetrics(previousFrom,previousTo,sections);
        var latest=advisor.channelMetrics(recentFrom,through,sections);
        String owner=latest.channelId();
        if(!earlier.channelId().equals(owner))throw new IllegalStateException("Canale cambiato");
        var before=year(earlier);var after=year(latest);
        var score=new LinkedHashMap<String,Object>();
        score.put("version",VERSION);score.put("channelId",owner);
        score.put("updatedAt",clock.instant().toString());
        score.put("currency","USD");
        score.put("method","Due periodi consecutivi di 365 giorni. Visualizzazioni e ricavi ogni 1.000 iscritti medi; crescita netta in percentuale sugli iscritti iniziali. Gli iscritti storici sono stimati a ritroso dal contatore attuale e dai saldi giornalieri ufficiali. Il contatore YouTube è arrotondato e gli ultimi giorni possono essere incompleti: il voto è indicativo. Tre indicatori equiponderati, stabilità = 5, ogni variazione relativa di 20% vale un punto, limiti 1–10. Non è un confronto con altri canali.");
        var categories=new ArrayList<Map<String,Object>>();
        Audience first=null,second=null;
        try {
            var stats=youtube.get(YouTubeStudioClient.DATA,"channels",Map.of("part","statistics","id",owner))
                    .path("items").path(0);
            if(!owner.equals(stats.path("id").asText()))throw new IllegalStateException("Canale non verificato");
            var counters=stats.path("statistics");
            long count=counters.path("subscriberCount").asLong(-1);
            if(counters.path("hiddenSubscriberCount").asBoolean(false)||count<=0)throw new IllegalStateException("Contatore non disponibile");
            score.put("currentSubscribers",count);
            LocalDate today=LocalDate.now(clock.withZone(PACIFIC));
            long observedTail=0;
            int observedTailDays=0;
            // Adjust for any complete days newer than the score window. Unobserved days
            // remain an explicitly disclosed anchor uncertainty, not fabricated zero rows.
            if(through.isBefore(today.minusDays(1))) {
                var tail=advisor.channelMetrics(through.plusDays(1),today.minusDays(1),List.of("ENGAGEMENT_DAILY"));
                var obs=tail.metrics().get("ENGAGEMENT_DAILY");
                if(obs!=null&&Set.of("RETURNED","PARTIAL").contains(obs.availability())) {
                    var daily=json.valueToTree(obs.data());
                    if(daily.isArray())for(var row:daily) {
                        var day=LocalDate.parse(row.path("day").asText());
                        if(day.isAfter(through)&&day.isBefore(today)&&validNet(row)) {
                            observedTail+=net(row);observedTailDays++;
                        }
                    }
                }
            }
            score.put("anchorNote","Stima basata su "+count+" iscritti rilevati il "+today+" (contatore arrotondato); correzione per "+observedTailDays+" giorni successivi osservati. Gli altri giorni recenti e rettifiche YouTube possono alterare la ricostruzione.");
            var b=netSeries(earlier,before.subscribers());
            var d=netSeries(latest,after.subscribers());
            second=audience(count-observedTail,d);
            first=audience(second.start(),b);
            if(first.start()<=0||second.start()<=0)throw new IllegalStateException("Base iscritti non ricostruibile");
            score.put("audienceEstimated",true);
            score.put("beforeAudience",first);score.put("afterAudience",second);
        }catch(RuntimeException ex) {
            first=null;second=null;
            score.remove("beforeAudience");score.remove("afterAudience");
            score.put("anchorNote","Non è stato possibile ricostruire una serie giornaliera completa e coerente degli iscritti. Nessun voto basato sui volumi assoluti.");
        }
        score.put("before",before);score.put("after",after);
        categories.add(normalized("views","Visualizzazioni","per 1.000 iscritti medi",before.views(),after.views(),first,second,false));
        categories.add(normalized("subscribers","Crescita iscritti","% rispetto agli iscritti iniziali",before.subscribers(),after.subscribers(),first,second,true));
        categories.add(normalized("revenue","Monetizzazione","USD per 1.000 iscritti medi",before.revenue(),after.revenue(),first,second,false));
        score.put("categories",categories);
        if(first!=null&&second!=null) {
            score.put("watchHoursBefore",rate(before.watchMinutes()==null?null:before.watchMinutes()/60,first.average(),1000));
            score.put("watchHoursAfter",rate(after.watchMinutes()==null?null:after.watchMinutes()/60,second.average(),1000));
        }
        if(categories.stream().allMatch(row->row.containsKey("score"))) {
            double value=categories.stream().mapToDouble(row->((Number)row.get("score")).doubleValue()).average().orElseThrow();
            score.put("score",Math.round(value*10)/10.0);
            score.put("assessment",value>=7?"Stiamo andando bene":value>=5?"Possiamo fare di meglio":"Dobbiamo migliorare");
        }else score.put("assessment","Dati insufficienti per un voto proporzionato");
        store.saveChannelScore(owner,score);
    }

    private static boolean validNet(JsonNode row){
        return row.path("subscribersGained").isIntegralNumber()&&row.path("subscribersLost").isIntegralNumber()
                &&row.path("subscribersGained").asLong()>=0&&row.path("subscribersLost").asLong()>=0;
    }
    private static long net(JsonNode row){return row.path("subscribersGained").asLong()-row.path("subscribersLost").asLong();}
    private List<Long> netSeries(PerformanceAdvisor.ChannelDetail d,Double expected) {
        var obs=d.metrics().get("ENGAGEMENT_DAILY");
        if(obs==null||!"RETURNED".equals(obs.availability())||expected==null)throw new IllegalStateException("Serie iscritti incompleta");
        JsonNode rows=json.valueToTree(obs.data());
        if(!rows.isArray())throw new IllegalStateException("Serie non valida");
        var daily=new TreeMap<LocalDate,Long>();
        for(var row:rows) {
            var day=LocalDate.parse(row.path("day").asText());
            if(!validNet(row)||day.isBefore(d.period().from())||day.isAfter(d.period().to())||daily.putIfAbsent(day,net(row))!=null)
                throw new IllegalStateException("Serie giornaliera incoerente");
        }
        var values=new ArrayList<Long>();
        for(var day=d.period().from();!day.isAfter(d.period().to());day=day.plusDays(1)) {
            if(!daily.containsKey(day))throw new IllegalStateException("Giorno mancante");
            values.add(daily.get(day));
        }
        if(Math.abs(values.stream().mapToLong(Long::longValue).sum()-expected)>0.001)throw new IllegalStateException("Saldo giornaliero non riconciliato");
        return values;
    }
    /** Mean of the daily opening/closing subscriber counts, reconstructed backwards. */
    static Audience audience(long end,List<Long> daily) {
        if(end<=0||daily.isEmpty())throw new IllegalArgumentException("Base iscritti non valida");
        long count=end;double sum=0;
        for(int i=daily.size()-1;i>=0;i--){
            long opening=Math.subtractExact(count,daily.get(i));
            if(opening<=0||count<=0)throw new IllegalArgumentException("Base storica non positiva");
            sum+=opening/2.0+count/2.0;count=opening;
        }
        return new Audience(count,end,sum/daily.size());
    }
    static Double rate(Double amount,double denominator,double scale){
        return amount==null||denominator<=0?null:amount/denominator*scale;
    }
    static Map<String,Object> normalized(String key,String label,String unit,Double before,Double after,Audience b,Audience a,boolean growth){
        var result=category(key,label,b==null?null:rate(before,growth?b.start():b.average(),growth?100:1000),
                a==null?null:rate(after,growth?a.start():a.average(),growth?100:1000));
        result.put("unit",unit);
        if(before!=null)result.put("totalBefore",before);
        if(after!=null)result.put("totalAfter",after);
        return result;
    }
    private Double metric(PerformanceAdvisor.ChannelDetail detail,String section,String key) {
        var obs=detail.metrics().get(section);
        if(obs==null||!"RETURNED".equals(obs.availability()))return null;
        JsonNode node=json.valueToTree(obs.data());
        if(!node.isArray()||node.size()!=1)return null;
        var val=node.path(0).path(key);
        return val.isNumber()&&Double.isFinite(val.asDouble())?val.asDouble():null;
    }
    private Year year(PerformanceAdvisor.ChannelDetail d) {
        Double gained=metric(d,"ENGAGEMENT","subscribersGained"),lost=metric(d,"ENGAGEMENT","subscribersLost");
        return new Year(d.period().from().toString(),d.period().to().toString(),
                metric(d,"CORE","views"),gained==null||lost==null?null:gained-lost,
                metric(d,"MONETARY","estimatedRevenue"),metric(d,"CORE","estimatedMinutesWatched"));
    }
    static double rating(double growthPercent){return Math.max(1,Math.min(10,5+growthPercent/20));}
    static Map<String,Object> category(String key,String label,Double before,Double after) {
        var out=new LinkedHashMap<String,Object>();
        out.put("key",key);out.put("label",label);
        if(before!=null)out.put("before",before);
        if(after!=null)out.put("after",after);
        if(before!=null&&after!=null&&before!=0) {
            double change=(after-before)/Math.abs(before)*100;
            out.put("change",change);out.put("score",rating(change));
        }
        return out;
    }
    record Audience(long start,long end,double average){}
    record Year(String from,String to,Double views,Double subscribers,Double revenue,Double watchMinutes) {}
}
