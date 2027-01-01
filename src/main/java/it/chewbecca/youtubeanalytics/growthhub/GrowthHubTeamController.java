package it.chewbecca.youtubeanalytics.growthhub;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/growth-hub")
@ConditionalOnProperty(name="app.growth-hub.enabled",havingValue="true")
public class GrowthHubTeamController {
    private final GrowthHubStore store;
    public GrowthHubTeamController(GrowthHubStore store) { this.store=store; }

    @GetMapping("/me")
    public ResponseEntity<?> me(@RequestHeader(value="X-Growth-Token",required=false) String token) {
        var member=store.sessionMember(token);
        return response(store.overview(member.id()));
    }
    @GetMapping("/weeks/{weekId}/tasks")
    public ResponseEntity<?> tasks(@RequestHeader(value="X-Growth-Token",required=false) String token,@PathVariable String weekId) {
        var member=store.sessionMember(token);
        var week=store.week(weekId);
        return response(Map.of("week",week,"tasks",store.tasks(member.id(),weekId)));
    }
    @PostMapping("/tasks/{id}/decision")
    public ResponseEntity<?> decide(@RequestHeader(value="X-Growth-Token",required=false) String token,
                                     @PathVariable String id,@RequestBody Decision request) {
        var member=store.sessionMember(token);
        return response(store.decide(member,id,request.revision(),request.decision(),request.choice()));
    }
    @PostMapping("/tasks/{id}/reply")
    public ResponseEntity<?> editReply(@RequestHeader(value="X-Growth-Token",required=false) String token,
                                      @PathVariable String id,@RequestBody ReplyEdit request) {
        var member=store.sessionMember(token);
        return response(store.editReply(member,id,request.revision(),request.reply()));
    }
    public record ReplyEdit(int revision,String reply) {}

    private static ResponseEntity<?> response(Object body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
    public record Decision(int revision,String decision,String choice) {
        public Decision(int revision,String decision){this(revision,decision,null);}
    }
}

