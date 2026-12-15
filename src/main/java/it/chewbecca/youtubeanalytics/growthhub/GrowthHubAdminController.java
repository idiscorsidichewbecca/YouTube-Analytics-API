package it.chewbecca.youtubeanalytics.growthhub;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.springframework.http.HttpStatus.FORBIDDEN;

/** Existing ADMIN authentication plus a non-simple request header on every mutation. */
@RestController
@RequestMapping("/admin/growth-hub")
@ConditionalOnProperty(name="app.growth-hub.enabled",havingValue="true")
public class GrowthHubAdminController {
    private final GrowthHubStore store;
    private final GrowthHubCoordinator coordinator;
    public GrowthHubAdminController(GrowthHubStore store,GrowthHubCoordinator coordinator) {
        this.store=store;this.coordinator=coordinator;
    }
    private void admin(Authentication authentication) {
        if(authentication==null||authentication.getAuthorities().stream().noneMatch(a->"ROLE_ADMIN".equals(a.getAuthority())))
            throw new ResponseStatusException(FORBIDDEN,"Solo admin");
    }
    private void mutate(Authentication auth,String header) {
        admin(auth);
        if(!"true".equals(header))throw new ResponseStatusException(FORBIDDEN,"Header X-Growth-Admin richiesto");
    }
    @GetMapping("/members/{id}/summary")
    public ResponseEntity<?> summary(Authentication auth,@PathVariable String id) {
        admin(auth);
        return response(store.overview(id,true));
    }
    @GetMapping("/members/{id}/reports")
    public ResponseEntity<?> reports(Authentication auth,@PathVariable String id) {
        admin(auth);
        return response(store.displayReports(id,true));
    }

    @GetMapping("/status")
    public ResponseEntity<?> status(Authentication auth) { admin(auth);return response(coordinator.adminStatus()); }
    @PostMapping("/automation/resume")
    public ResponseEntity<?> resumeAutomation(Authentication auth,@RequestHeader("X-Growth-Admin") String header) {
        mutate(auth,header);return response(coordinator.resumeAutomation());
    }
    @GetMapping("/automation/tests")
    public ResponseEntity<?> tests(Authentication auth) { admin(auth);return response(coordinator.testStatus()); }
    @PostMapping("/automation/tests/{job}")
    public ResponseEntity<?> test(Authentication auth,@RequestHeader("X-Growth-Admin") String header,@PathVariable String job) {
        mutate(auth,header);return response(coordinator.requestTest(job));
    }
    @PostMapping("/automation/tests/{runId}/cancel")
    public ResponseEntity<?> cancelTest(Authentication auth,@RequestHeader("X-Growth-Admin") String header,@PathVariable String runId) {
        mutate(auth,header);return response(coordinator.cancelTest(runId));
    }
    @GetMapping("/members")
    public ResponseEntity<?> members(Authentication auth) { admin(auth);return response(store.members()); }
    @GetMapping("/members/{id}/overview")
    public ResponseEntity<?> overview(Authentication auth,@PathVariable String id) { admin(auth);return response(store.overview(id)); }
    @PutMapping("/schedule")
    public ResponseEntity<?> schedule(Authentication auth,@RequestHeader("X-Growth-Admin") String header,
                                       @RequestBody GrowthHubStore.Schedule schedule) {
        mutate(auth,header);return response(coordinator.updateSchedule(schedule));
    }
    @GetMapping("/accounts")
    public ResponseEntity<?> accounts(Authentication auth) { admin(auth);return response(store.loginProfiles()); }
    @PostMapping("/accounts/{username}/invite")
    public ResponseEntity<?> invite(Authentication auth,@RequestHeader("X-Growth-Admin") String header,
                                    @PathVariable String username) {
        mutate(auth,header);return response(store.issueInvite(username,true));
    }
    @PutMapping("/accounts/{username}")
    public ResponseEntity<?> provision(Authentication auth,@RequestHeader("X-Growth-Admin") String header,
                                       @PathVariable String username,@RequestBody GrowthHubLoginController.Password request) {
        mutate(auth,header);store.provisionLogin(username,request.password(),true);return response(Map.of("status","OK"));
    }
    @PostMapping("/accounts/{username}/disable")
    public ResponseEntity<?> disable(Authentication auth,@RequestHeader("X-Growth-Admin") String header,@PathVariable String username) {
        mutate(auth,header);store.disableLogin(username);return response(Map.of("status","OK"));
    }
    private static ResponseEntity<?> response(Object body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
