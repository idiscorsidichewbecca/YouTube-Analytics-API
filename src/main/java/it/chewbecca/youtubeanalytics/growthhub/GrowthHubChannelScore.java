package it.chewbecca.youtubeanalytics.growthhub;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.chewbecca.youtubeanalytics.performance.PerformanceAdvisor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.time.*;
import java.util.*;

@Service
@ConditionalOnProperty(name="app.growth-hub.enabled",havingValue="true")
public class GrowthHubChannelScore {
    private final PerformanceAdvisor advisor;
    private final GrowthHubStore store;
    private final ObjectMapper json;
    private final Clock clock;
    public GrowthHubChannelScore(PerformanceAdvisor advisor,GrowthHubStore store,ObjectMapper json,Clock clock) {
        this.advisor=advisor;this.store=store;this.json=json;this.clock=clock;
    }
    public void refresh(LocalDate through) {
        LocalDate recentFrom=through.minusYears(1).plusDays(1);
        LocalDate previousTo=recentFrom.minusDays(1);
        LocalDate previousFrom=previousTo.minusYears(1).plusDays(1);
        var earlier=advisor.channelMetrics(previousFrom,previousTo,List.of("CORE","ENGAGEMENT","MONETARY"));
        var latest=advisor.channelMetrics(recentFrom,through,List.of("CORE","ENGAGEMENT","MONETARY"));
        if(!earlier.channelId().equals(latest.channelId()))throw new IllegalStateException("Canale cambiato");
        var before=year(earlier);var after=year(latest);
        var score=new LinkedHashMap<String,Object>();
        score.put("updatedAt",clock.instant().toString());
        score.put("before",before);score.put("after",after);
        var categories=new ArrayList<Map<String,Object>>();
        categories.add(category("views","Visualizzazioni",before.views(),after.views()));
        categories.add(category("subscribers","Iscritti netti",before.subscribers(),after.subscribers()));
        categories.add(category("revenue","Ricavi stimati",before.revenue(),after.revenue()));
        score.put("categories",categories);
        if(categories.stream().allMatch(row->row.containsKey("score"))) {
            double value=categories.stream().mapToDouble(row->((Number)row.get("score")).doubleValue()).average().orElseThrow();
            score.put("score",Math.round(value*10)/10.0);
            score.put("assessment",value>=7?"Stiamo andando bene":value>=5?"Possiamo fare di meglio":"Dobbiamo migliorare");
        }else score.put("assessment","Dati insufficienti per un voto completo");
        score.put("method","Confronto degli ultimi 12 mesi con i 12 precedenti. Tre indicatori con lo stesso peso. Stabilità = 5; +20% = un punto in più, −20% = un punto in meno; intervallo 1–10. Non è un confronto con altri canali.");
        score.put("currency","USD");
        store.saveChannelScore(latest.channelId(),score);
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
        if(before!=null&&after!=null&&before>0) {
            double change=(after-before)/before*100;
            out.put("change",change);out.put("score",rating(change));
        }
        return out;
    }
    record Year(String from,String to,Double views,Double subscribers,Double revenue,Double watchMinutes) {}
}
