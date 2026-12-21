package it.chewbecca.youtubeanalytics.growthhub;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class GrowthHubGalliReportTest {
    @Test void combinesReportsWithoutMutatingOriginalEvidence() throws Exception {
        var json=new ObjectMapper();
        var primary=new GrowthHubStore.Report("g","week","matteo-galli","READY","Growth","Summary",
            json.readTree("{\"channel\":{},\"resultUpdates\":[{\"id\":\"g\"}],\"editorialDiscovery\":{\"g\":true}}"));
        var revenue=new GrowthHubStore.Report("s","week","matteo-segalla","PARTIAL","Revenue","Summary",
            json.readTree("{\"rpm\":{},\"revenue\":{},\"historicalRevenue\":{},\"resultUpdates\":[{\"id\":\"s\"}],\"editorialDiscovery\":{\"s\":true}}"));
        var merged=GrowthHubStore.combineGalliReports(primary,revenue);
        assertThat(merged.memberId()).isEqualTo("matteo-galli");
        assertThat(merged.status()).isEqualTo("PARTIAL");
        assertThat(merged.evidence().has("revenue")).isTrue();
        assertThat(merged.evidence().has("historicalRevenue")).isTrue();
        assertThat(merged.evidence().has("channel")).isTrue();
        assertThat(merged.evidence().path("resultUpdates").size()).isEqualTo(2);
        assertThat(merged.evidence().path("editorialDiscovery").path("g").asBoolean()).isTrue();
        assertThat(primary.evidence().has("revenue")).isFalse();
    }
}
