package it.chewbecca.youtubeanalytics.growthhub;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/growth-hub")
@ConditionalOnProperty(name="app.growth-hub.enabled",havingValue="true")
public class GrowthHubLoginController {
    private final GrowthHubStore store;
    private final GrowthHubCoordinator coordinator;
    public GrowthHubLoginController(GrowthHubStore store,GrowthHubCoordinator coordinator) {
        this.store=store;this.coordinator=coordinator;
    }

    @PostMapping("/session/login")
    public ResponseEntity<?> login(@RequestBody Login request) {
        return response(store.login(request.username(),request.password()));
    }
    @PostMapping("/session/first-access")
    public ResponseEntity<?> firstAccess(@RequestBody FirstAccess request) {
        return response(store.firstAccess(request.username(),request.code(),request.password()));
    }
    @PostMapping("/session/password")
    public ResponseEntity<?> change(@RequestHeader(value="X-Growth-Token",required=false) String token,
                                    @RequestBody Password request) {
        return response(store.changeInitialPassword(token,request.password()));
    }
    @PostMapping("/session/logout")
    public ResponseEntity<?> logout(@RequestHeader(value="X-Growth-Token",required=false) String token) {
        store.logoutSession(token);return response(Map.of("status","OK"));
    }

    @GetMapping("/admin/members/{id}/summary")
    public ResponseEntity<?> summary(@RequestHeader(value="X-Growth-Token",required=false) String token,@PathVariable String id) {
        store.requireHubAdmin(token);
        return response(store.overview(id,true));
    }
    @GetMapping("/admin/members/{id}/reports")
    public ResponseEntity<?> reports(@RequestHeader(value="X-Growth-Token",required=false) String token,@PathVariable String id) {
        store.requireHubAdmin(token);
        return response(store.displayReports(id,true));
    }

    @GetMapping("/admin/status")
    public ResponseEntity<?> status(@RequestHeader(value="X-Growth-Token",required=false) String token) {
        store.requireHubAdmin(token);return response(coordinator.adminStatus());
    }
    @PostMapping("/admin/automation/resume")
    public ResponseEntity<?> resumeAutomation(@RequestHeader(value="X-Growth-Token",required=false) String token) {
        store.requireHubAdmin(token);return response(coordinator.resumeAutomation());
    }
    @GetMapping("/admin/automation/tests")
    public ResponseEntity<?> tests(@RequestHeader(value="X-Growth-Token",required=false) String token) {
        store.requireHubAdmin(token);return response(coordinator.testStatus());
    }
    @PostMapping("/admin/automation/tests/{job}")
    public ResponseEntity<?> test(@RequestHeader(value="X-Growth-Token",required=false) String token,@PathVariable String job) {
        store.requireHubAdmin(token);return response(coordinator.requestTest(job));
    }
    @PostMapping("/admin/automation/tests/{runId}/cancel")
    public ResponseEntity<?> cancelTest(@RequestHeader(value="X-Growth-Token",required=false) String token,@PathVariable String runId) {
        store.requireHubAdmin(token);return response(coordinator.cancelTest(runId));
    }
    @GetMapping("/admin/members")
    public ResponseEntity<?> members(@RequestHeader(value="X-Growth-Token",required=false) String token) {
        store.requireHubAdmin(token);return response(store.members());
    }
    @GetMapping("/admin/members/{id}/overview")
    public ResponseEntity<?> overview(@RequestHeader(value="X-Growth-Token",required=false) String token,@PathVariable String id) {
        store.requireHubAdmin(token);return response(store.overview(id));
    }
    @PutMapping("/admin/schedule")
    public ResponseEntity<?> schedule(@RequestHeader(value="X-Growth-Token",required=false) String token,
                                      @RequestBody GrowthHubStore.Schedule schedule) {
        store.requireHubAdmin(token);return response(coordinator.updateSchedule(schedule));
    }
    @GetMapping("/admin/accounts")
    public ResponseEntity<?> accounts(@RequestHeader(value="X-Growth-Token",required=false) String token) {
        store.requireHubAdmin(token);return response(store.loginProfiles());
    }
    @PostMapping("/admin/accounts/{username}/invite")
    public ResponseEntity<?> invite(@RequestHeader(value="X-Growth-Token",required=false) String token,
                                    @PathVariable String username) {
        store.requireHubAdmin(token);return response(store.issueInvite(username,false));
    }
    @PutMapping("/admin/accounts/{username}")
    public ResponseEntity<?> provision(@RequestHeader(value="X-Growth-Token",required=false) String token,
                                       @PathVariable String username,@RequestBody Password request) {
        store.requireHubAdmin(token);store.provisionLogin(username,request.password(),false);
        return response(Map.of("status","OK"));
    }
    @PostMapping("/admin/accounts/{username}/disable")
    public ResponseEntity<?> disable(@RequestHeader(value="X-Growth-Token",required=false) String token,
                                     @PathVariable String username) {
        store.requireHubAdmin(token);store.disableLogin(username);return response(Map.of("status","OK"));
    }
    private static ResponseEntity<?> response(Object body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
    public record Login(String username,String password) {}
    public record FirstAccess(String username,String code,String password) {}
    public record Password(String password) {}
}
