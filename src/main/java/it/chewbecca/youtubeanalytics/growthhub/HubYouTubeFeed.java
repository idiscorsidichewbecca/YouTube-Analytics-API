package it.chewbecca.youtubeanalytics.growthhub;

import com.fasterxml.jackson.databind.JsonNode;
import it.chewbecca.youtubeanalytics.client.YouTubeStudioClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;

@Component
@ConditionalOnProperty(name="app.growth-hub.enabled",havingValue="true")
final class HubYouTubeFeed {
    private static final String ATOM="http://www.w3.org/2005/Atom";
    private static final String YT="http://www.youtube.com/xml/schemas/2015";
    private static final int MAX_BYTES=256*1024;
    private final String channel;
    private final YouTubeStudioClient youtube;
    private static class Client {
        static final HttpClient HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    }
    record Video(String id,String title,Instant published) {}
    HubYouTubeFeed(@Value("${app.google.expected-channel-id:}") String channel,YouTubeStudioClient youtube) {
        this.channel=channel;this.youtube=youtube;
    }
    List<Video> read() throws Exception {
        if(channel==null||!channel.matches("UC[A-Za-z0-9_-]{22}"))throw new IllegalStateException("Canale YouTube non configurato");
        var uri=URI.create("https://www.youtube.com/xml/feeds/videos.xml?channel_id="+channel);
        var req=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8)).header("Accept","application/atom+xml, application/xml").GET().build();
        var res=Client.HTTP.send(req,HttpResponse.BodyHandlers.ofInputStream());
        try(var body=res.body()) {
            if(res.statusCode()!=200)throw new IllegalStateException("Feed YouTube HTTP "+res.statusCode());
            byte[] data=body.readNBytes(MAX_BYTES+1);
            if(data.length>MAX_BYTES)throw new IllegalStateException("Feed YouTube oltre limite");
            return parse(data,channel);
        }
    }
    static List<Video> parse(byte[] data,String channel) throws Exception {
        if(data.length>MAX_BYTES)throw new IllegalArgumentException("Feed oltre limite");
        var factory=DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities",false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        var doc=factory.newDocumentBuilder().parse(new ByteArrayInputStream(data));
        if(!"feed".equals(doc.getDocumentElement().getLocalName())||!ATOM.equals(doc.getDocumentElement().getNamespaceURI()))
            throw new IllegalArgumentException("Feed Atom non valido");
        var entries=doc.getElementsByTagNameNS(ATOM,"entry");
        var videos=new LinkedHashMap<String,Video>();
        for(int i=0;i<Math.min(entries.getLength(),50);i++){
            var entry=(Element)entries.item(i);
            String id=field(entry,YT,"videoId"),owner=field(entry,YT,"channelId"),title=field(entry,ATOM,"title");
            if(!channel.equals(owner)||!id.matches("[A-Za-z0-9_-]{11}")||title.isBlank())continue;
            try{
                var published=Instant.parse(field(entry,ATOM,"published"));
                videos.putIfAbsent(id,new Video(id,title,published));
            }catch(java.time.format.DateTimeParseException ignored){}
        }
        return List.copyOf(videos.values());
    }
    private static String field(Element entry,String namespace,String name) {
        var nodes=entry.getElementsByTagNameNS(namespace,name);
        return nodes.getLength()==0?"":nodes.item(0).getTextContent().strip();
    }
    /** The feed is a discovery source; only a verified public video that is no longer upcoming can notify. */
    List<Video> verify(List<Video> candidates,Instant now) {
        if(candidates.isEmpty())return List.of();
        var byId=new HashMap<String,Video>();
        candidates.forEach(v->byId.put(v.id(),v));
        var root=youtube.get(YouTubeStudioClient.DATA,"videos",Map.of(
            "part","snippet,status,liveStreamingDetails","id",String.join(",",byId.keySet())));
        var result=new ArrayList<Video>();
        if(root==null||!root.path("items").isArray())throw new IllegalStateException("Risposta YouTube incompleta");
        for(JsonNode item:root.path("items")){
            var original=byId.get(item.path("id").asText());
            if(original==null)continue;
            var snippet=item.path("snippet");
            if(!channel.equals(snippet.path("channelId").asText())||
                !"public".equals(item.path("status").path("privacyStatus").asText())||
                "upcoming".equals(snippet.path("liveBroadcastContent").asText()))continue;
            String title=snippet.path("title").asText(original.title());
            Instant at=original.published();
            var started=item.path("liveStreamingDetails").path("actualStartTime").asText("");
            if(!started.isBlank())try{at=Instant.parse(started);}catch(java.time.format.DateTimeParseException ignored){continue;}
            if(!at.isAfter(now)&&!title.isBlank())result.add(new Video(original.id(),title,at));
        }
        return result.stream().sorted(Comparator.comparing(Video::published)).toList();
    }
}
