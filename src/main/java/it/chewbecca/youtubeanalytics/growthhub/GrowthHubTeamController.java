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

    @GetMapping("/me/summary")
    public ResponseEntity<?> summary(@RequestHeader(value="X-Growth-Token",required=false) String token) {
        var member=store.sessionMember(token);
        return response(store.overview(member.id(),true));
    }
    @GetMapping("/me/reports")
    public ResponseEntity<?> reports(@RequestHeader(value="X-Growth-Token",required=false) String token) {
        var member=store.sessionMember(token);
        return response(store.displayReports(member.id(),true));
    }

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
    @GetMapping("/tasks/{id}/thumbnail/{choice}")
    public ResponseEntity<byte[]> thumbnail(@RequestHeader(value="X-Growth-Token",required=false) String token,
                                             @PathVariable String id,@PathVariable String choice) {
        var member=store.sessionMember(token);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(org.springframework.http.MediaType.IMAGE_JPEG)
                .header("X-Content-Type-Options","nosniff")
                .body(store.thumbnailImage(member,id,choice));
    }
    private static ResponseEntity<?> response(Object body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
    public record Decision(int revision,String decision,String choice) {
        public Decision(int revision,String decision){this(revision,decision,null);}
    }
}
