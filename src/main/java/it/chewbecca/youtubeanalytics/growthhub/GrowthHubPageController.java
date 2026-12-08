package it.chewbecca.youtubeanalytics.growthhub;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
@ConditionalOnProperty(name="app.growth-hub.enabled",havingValue="true")
public class GrowthHubPageController {
    @GetMapping({"/hub","/hub/"})
    public String home() { return "redirect:/hub/index.html"; }
}
