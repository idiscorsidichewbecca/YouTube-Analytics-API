package it.chewbecca.youtubeanalytics.growthhub;

import com.fasterxml.jackson.databind.JsonNode;
import it.chewbecca.youtubeanalytics.meta.api.model.InstagramMediaType;
import it.chewbecca.youtubeanalytics.meta.api.model.MetaSortBy;
import it.chewbecca.youtubeanalytics.meta.api.model.MetaSortOrder;
import it.chewbecca.youtubeanalytics.meta.client.MetaGraphClient;
import it.chewbecca.youtubeanalytics.meta.oauth.MetaAccessTokenService;
import it.chewbecca.youtubeanalytics.meta.service.InstagramAnalyticsService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.time.*;
import java.util.*;

@Service
@ConditionalOnProperty(name="app.growth-hub.enabled",havingValue="true")
public class GrowthHubInstagram {
    private final MetaAccessTokenService tokens;
    private final MetaGraphClient graph;
    private final InstagramAnalyticsService analytics;
    private final Clock clock;
    private final org.springframework.jdbc.core.JdbcTemplate localDb;
    public GrowthHubInstagram(MetaAccessTokenService tokens,MetaGraphClient graph,InstagramAnalyticsService analytics,Clock clock,org.springframework.jdbc.core.JdbcTemplate localDb){
        this.tokens=tokens;this.graph=graph;this.analytics=analytics;this.clock=clock;this.localDb=localDb;
    }
    private static String id(String value){
        if(value==null||!value.matches("[0-9]{5,32}"))throw new IllegalArgumentException("ID Instagram non valido");
        return value;
    }
    private Set<String> scopes(){
        return new HashSet<>(Arrays.asList(Objects.toString(tokens.requireCredential().getScopes(),"").split("\\s+")));
    }
    public Map<String,Object> permissions(){
        var c=tokens.requireCredential();tokens.getPageAccessToken();
        var out=new LinkedHashMap<String,Object>();
        out.put("username",c.getInstagramUsername());out.put("accountId",c.getInstagramAccountId());
        var granted=new TreeMap<String,Boolean>();var scopes=scopes();
        for(String scope:List.of("instagram_basic","instagram_content_publish","instagram_manage_insights","instagram_manage_comments","instagram_manage_messages","pages_read_engagement","pages_show_list","business_management"))
            granted.put(scope,scopes.contains(scope));
        out.put("storedGrantedScopes",granted);
        out.put("note","Permessi registrati durante OAuth; una lettura reale verifica l'accesso alla risorsa, non garantisce scrittura.");
        return out;
    }
    private String owner(){return id(tokens.requireCredential().getInstagramAccountId());}
    private String username(){return Objects.toString(tokens.requireCredential().getInstagramUsername(),"");}
    private String token(){return tokens.getPageAccessTokenForInstagram(owner(),false);}
    private void commentsScope(){
        if(!scopes().contains("instagram_manage_comments"))throw new IllegalStateException("Ricollega Meta con instagram_manage_comments");
    }
    private JsonNode ownedReel(String media){
        var r=graph.get("/"+id(media),token(),Map.of("fields","id,username,media_product_type,caption,permalink,timestamp"),"verifica Reel proprietario");
        if(!media.equals(r.path("id").asText())||!"REELS".equals(r.path("media_product_type").asText())||username().isBlank()||!username().equalsIgnoreCase(r.path("username").asText()))
            throw new IllegalArgumentException("Reel del profilo collegato non verificato");
        return r;
    }
    public Map<String,Object> reels(LocalDate from,LocalDate to,int page,int size){
        if(from==null||to==null||from.isAfter(to)||from.plusDays(89).isBefore(to)||size<1||size>20||page<0||page>20)
            throw new IllegalArgumentException("Finestra massima 90 giorni; pagina 0–20; dimensione 1–20");
        var r=analytics.media(from,to,InstagramMediaType.REEL,null,page,size,MetaSortBy.PUBLISHED_AT,MetaSortOrder.DESC,false);
        var items=r.items().stream().map(m->{
            var row=new LinkedHashMap<String,Object>();row.put("mediaId",m.id());row.put("caption",m.caption());row.put("timestamp",m.timestamp());row.put("permalink",m.permalink());row.put("likes",m.likeCount());row.put("comments",m.commentsCount());return row;
        }).toList();
        return Map.of("items",items,"page",page,"totalPages",r.totalPages(),"totalElements",r.totalElements(),"warnings",r.warnings(),"note","Catalogo limitato alla copertura del client; metriche del singolo Reel lifetime alla rilevazione.");
    }
    /** Exact source hashes for future uploads; older filename matches are candidates only. */
    public Map<String,Object> pairs(){
        var exact=localDb.query("""
            select y.youtube_video_id, i.media_id, y.title, y.publish_at, i.publish_at
            from short_publication_drafts y join ig_reel_schedule i on i.source_hash=y.source_hash
            where i.account_id=? and i.state='PUBLISHED' and i.media_id is not null
              and y.status='SCHEDULED' and y.youtube_video_id is not null and y.publish_at<=?
              and (select count(*) from short_publication_drafts yy where yy.source_hash=y.source_hash and yy.youtube_video_id is not null)=1
            order by y.publish_at desc limit 30
            """,(r,n)->Map.of("youtubeId",r.getString(1),"instagramId",r.getString(2),"title",r.getString(3),
                "youtubePublishedAt",r.getObject(4,OffsetDateTime.class).toString(),"instagramScheduledAt",r.getObject(5,OffsetDateTime.class).toString(),"evidence","Identico SHA-256 del file originale"),owner(),OffsetDateTime.now(clock));
        var candidates=localDb.query("""
            select y.youtube_video_id,i.media_id,y.title,b.filename,y.publish_at,i.publish_at
            from short_publication_drafts y join ig_reel_batch_draft b on b.filename=y.batch_filename
            join ig_reel_schedule i on i.id=b.reel_id and i.account_id=b.account_id
            where i.account_id=? and i.state='PUBLISHED' and i.media_id is not null
              and y.status='SCHEDULED' and y.youtube_video_id is not null and y.publish_at<=?
              and y.source_hash is null
              and (select count(*) from short_publication_drafts yy where yy.batch_filename=y.batch_filename and yy.youtube_video_id is not null)=1
              and (select count(*) from ig_reel_batch_draft bb where bb.account_id=b.account_id and bb.filename=b.filename and bb.reel_id is not null)=1
            order by y.publish_at desc limit 30
            """,(r,n)->Map.of("youtubeId",r.getString(1),"instagramId",r.getString(2),"title",r.getString(3),
                "filename",r.getString(4),"youtubePublishedAt",r.getObject(5,OffsetDateTime.class).toString(),"instagramScheduledAt",r.getObject(6,OffsetDateTime.class).toString()),owner(),OffsetDateTime.now(clock));
        return Map.of("verifiedSourcePairs",exact,"historicalCandidates",candidates,
            "note","Verifica proprietà YouTube, stato pubblico, timestamp Meta reale e contesto prima del confronto. Il solo filename storico non prova identità del contenuto.");
    }
    public Map<String,Object> reelInsights(String media){
        var r=ownedReel(media);var m=analytics.mediaInsights(media,"views,reach,likes,comments,saved,shares,total_interactions,ig_reels_avg_watch_time,ig_reels_video_view_total_time");
        return Map.of("media",r,"metrics",m.metrics(),"warnings",m.warnings(),"observedAt",clock.instant(),"window","LIFETIME","watchTimeUnit","milliseconds");
    }
    public Map<String,Object> score(){
        LocalDate end=LocalDate.now(clock.withZone(ZoneOffset.UTC)).minusDays(3),start=end.minusDays(27),prevEnd=start.minusDays(1),prevStart=prevEnd.minusDays(27);
        String account=owner();
        var first=analytics.insights(prevStart,prevEnd,"views,reach,total_interactions","day","total_value",null,null);
        var second=analytics.insights(start,end,"views,reach,total_interactions","day","total_value",null,null);
        if(!account.equals(owner())||!account.equals(first.objectId())||!account.equals(second.objectId()))throw new IllegalStateException("Account cambiato");
        Double bv=total(first,"views"),av=total(second,"views"),br=total(first,"reach"),ar=total(second,"reach"),bi=total(first,"total_interactions"),ai=total(second,"total_interactions");
        var categories=List.of(GrowthHubChannelScore.category("views","Visualizzazioni",bv,av),GrowthHubChannelScore.category("reach","Account raggiunti",br,ar),GrowthHubChannelScore.category("engagement","Interazioni ogni 100 account raggiunti",ratio(bi,br),ratio(ai,ar)));
        var result=new LinkedHashMap<String,Object>();result.put("version","INSTAGRAM_28D_V1");result.put("beforeFrom",prevStart);result.put("beforeTo",prevEnd);result.put("afterFrom",start);result.put("afterTo",end);result.put("updatedAt",clock.instant());result.put("followersNow",analytics.account().followersCount());result.put("categories",categories);
        result.put("method","Due finestre UTC consecutive di 28 giorni. Views e reach assolute; interazioni per 100 account raggiunti. Voto relativo: stabilità 5, ogni variazione del 20% un punto, limiti 1–10. Non normalizzato per follower storici, non confrontabile direttamente con voto YouTube annuale.");
        if(categories.stream().allMatch(c->c.containsKey("score")))result.put("score",Math.round(categories.stream().mapToDouble(c->((Number)c.get("score")).doubleValue()).average().orElseThrow()*10)/10.0);
        result.put("status",result.containsKey("score")?"READY":"PARTIAL");return result;
    }
    private static Double total(it.chewbecca.youtubeanalytics.meta.api.model.MetaApiModels.InsightsResponse r,String key){
        return r.metrics().stream().filter(m->key.equals(m.name())).map(m->m.totalValue()).filter(Objects::nonNull).filter(JsonNode::isNumber).map(JsonNode::asDouble).filter(v->Double.isFinite(v)&&v>=0).findFirst().orElse(null);
    }
    private static Double ratio(Double a,Double b){return a==null||b==null||b<=0?null:a/b*100;}
    private static final String COMMENT_FIELDS="id,text,username,hidden,timestamp";
    public Map<String,Object> comments(String media,String after){
        commentsScope();ownedReel(media);
        var p=new LinkedHashMap<String,Object>();p.put("fields",COMMENT_FIELDS);p.put("limit",25);
        if(after!=null&&!after.isBlank()){if(after.length()>2048)throw new IllegalArgumentException("Cursor non valido");p.put("after",after);}
        var r=graph.get("/"+media+"/comments",token(),p,"commenti Reel");
        var out=new LinkedHashMap<String,Object>();out.put("items",r.path("data"));out.put("nextCursor",r.path("paging").hasNonNull("next")?r.path("paging").path("cursors").path("after").asText(null):null);return out;
    }
    private JsonNode comment(String media,String comment){
        ownedReel(media);commentsScope();id(comment);
        var c=graph.get("/"+comment,token(),Map.of("fields",COMMENT_FIELDS+",media"),"verifica commento Instagram");
        if(!comment.equals(c.path("id").asText())||!media.equals(c.path("media").path("id").asText())||!c.path("text").isTextual()||!c.path("hidden").isBoolean()||!c.path("username").isTextual()||username().equalsIgnoreCase(c.path("username").asText()))
            throw new IllegalArgumentException("Commento di terzi sul Reel non verificato");
        return c;
    }
    public Map<String,Object> thread(String media,String comment){
        var c=comment(media,comment);var replies=graph.get("/"+comment+"/replies",token(),Map.of("fields","id,text,username","limit",50),"risposte Instagram");
        return Map.of("comment",c,"replies",replies.path("data"),"complete",!replies.path("paging").hasNonNull("next"));
    }
    private boolean alreadyReplied(Map<String,Object> t){
        if(!Boolean.TRUE.equals(t.get("complete")))throw new IllegalArgumentException("Thread incompleto; verifica manuale");
        var replies=(JsonNode)t.get("replies");
        if(!replies.isArray())throw new IllegalArgumentException("Risposte non verificabili");
        for(var r:replies){
            if(!r.path("username").isTextual())throw new IllegalArgumentException("Autore risposta non verificabile");
            if(username().equalsIgnoreCase(r.path("username").asText()))return true;
        }
        return false;
    }
    public record CaptionDraft(String id,String owner,String jobId,String before,String after){}
    public CaptionDraft prepareCaption(String job,String caption,OffsetDateTime executeAt){
        if(job==null||!job.matches("[a-f0-9-]{36}"))throw new IllegalArgumentException("ID programmazione non valido");
        String after=Objects.toString(caption,"").strip();
        if(after.isBlank()||after.codePointCount(0,after.length())>2200)throw new IllegalArgumentException("Caption: massimo 2200 caratteri");
        String account=owner();
        var rows=localDb.query("""
            select caption from ig_reel_schedule where id=? and account_id=? and state='SCHEDULED'
              and container_id is null and next_attempt_at>? and publish_at>?
            """,(r,n)->r.getString(1),job,account,executeAt.plusMinutes(5),executeAt.plusHours(1));
        if(rows.size()!=1||rows.getFirst().equals(after))throw new IllegalArgumentException("Reel non modificabile nella prossima finestra o caption invariata");
        return new CaptionDraft(UUID.randomUUID().toString(),account,job,rows.getFirst(),after);
    }
    public Map<String,Object> applyCaption(CaptionDraft d,boolean dryRun){
        if(!owner().equals(d.owner()))return Map.of("status","STALE");
        var now=OffsetDateTime.now(clock);
        if(dryRun){
            var count=localDb.queryForObject("""
                select count(*) from ig_reel_schedule where id=? and account_id=? and state='SCHEDULED'
                  and container_id is null and caption=? and next_attempt_at>? and publish_at>?
                """,Integer.class,d.jobId(),d.owner(),d.before(),now,now);
            return Map.of("status",Integer.valueOf(1).equals(count)?"DRY_RUN":"STALE");
        }
        int changed=localDb.update("""
            update ig_reel_schedule set caption=? where id=? and account_id=? and state='SCHEDULED'
              and container_id is null and caption=? and next_attempt_at>? and publish_at>?
            """,d.after(),d.jobId(),d.owner(),d.before(),now,now);
        return changed==1?Map.of("status","APPLIED","providerId",d.jobId()):Map.of("status","STALE");
    }
    public record Draft(String id,String owner,String media,String comment,String action,String before,String after){}
    public Draft prepare(String media,String comment,String action,String reply){
        if(!Set.of("REPLY","HIDE").contains(action))throw new IllegalArgumentException("Azione non supportata");
        var t=thread(media,comment);var c=(JsonNode)t.get("comment");
        if(c.path("hidden").asBoolean())throw new IllegalArgumentException("Commento già nascosto");
        String before=c.path("text").asText();if(before.isBlank()||before.length()>2000)throw new IllegalArgumentException("Testo non gestibile");
        String after="HIDE".equals(action)?"Nascondi questo commento (senza eliminarlo)":Objects.toString(reply,"").strip();
        if(after.isBlank()||after.length()>1000||after.equals(before))throw new IllegalArgumentException("Risposta non valida");
        if("REPLY".equals(action)&&alreadyReplied(t))throw new IllegalArgumentException("Risposta del canale già presente");
        return new Draft(UUID.randomUUID().toString(),owner(),media,comment,action,before,after);
    }
    public Map<String,Object> apply(Draft d,boolean dryRun){
        if(!owner().equals(d.owner()))return Map.of("status","STALE");
        var t=thread(d.media(),d.comment());var c=(JsonNode)t.get("comment");
        if(!d.before().equals(c.path("text").asText())||c.path("hidden").asBoolean())return Map.of("status","STALE");
        if("REPLY".equals(d.action())&&alreadyReplied(t))return Map.of("status","STALE");
        if(!Set.of("REPLY","HIDE").contains(d.action()))throw new IllegalArgumentException("Azione non valida");
        if(dryRun)return Map.of("status","DRY_RUN");
        if("HIDE".equals(d.action())){
            var r=graph.post("/"+id(d.comment()),token(),Map.of("hide","true"),"nascondi commento Instagram");
            if(!r.path("success").asBoolean(false))return Map.of("status","UNKNOWN");
            return Map.of("status","APPLIED","providerId",d.comment());
        }
        var r=graph.post("/"+id(d.comment())+"/replies",token(),Map.of("message",d.after()),"risposta commento Instagram");
        if(!r.path("id").isTextual()||r.path("id").asText().isBlank())return Map.of("status","UNKNOWN");
        return Map.of("status","APPLIED","providerId",r.path("id").asText());
    }
}
