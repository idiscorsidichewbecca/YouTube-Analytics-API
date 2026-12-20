package it.chewbecca.youtubeanalytics.growthhub;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@ConditionalOnProperty(name="app.growth-hub.enabled",havingValue="true")
public class HubQuizController {
    private final GrowthHubStore store;
    private final Clock clock;
    private final ObjectMapper json;

    public HubQuizController(GrowthHubStore store, Clock clock, ObjectMapper json) {
        this.store=store; this.clock=clock; this.json=json;
    }

    // Deliberately separate from the admin's read-only profile preview and publishing APIs.
    @GetMapping("/growth-hub/quiz")
    public ResponseEntity<?> quiz(@RequestHeader("X-Growth-Token") String token) {
        if (!"filippo".equals(store.sessionMember(token).id()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Quiz riservati a Filippo");
        var now=clock.instant();
        var week=HubAgenda.week(now);
        var rows=store.hubDatabase().query("select items::text from gh_filippo_quiz where week_start=?",
                (r,i)->r.getString(1),week);
        var items=json.createArrayNode();
        if (!rows.isEmpty() && !now.isBefore(week.atTime(9,0).atZone(HubAgenda.ROME).toInstant())) {
            try { items.addAll((com.fasterxml.jackson.databind.node.ArrayNode)json.readTree(rows.getFirst())); }
            catch (Exception e) { throw new IllegalStateException("Quiz non leggibili",e); }
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
            Map.of("week",week.toString(),"items",items,"expiresAt",HubAgenda.expires(week).toString()));
    }
}
