package it.chewbecca.youtubeanalytics.growthhub;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class GrowthHubMemoryGuardTest {
    @Test void heavyAndLightAdmissionHaveSeparateHysteresis() {
        assertThat(GrowthHubMemoryGuard.blocked(false,.824,.85,.78)).isFalse();
        assertThat(GrowthHubMemoryGuard.blocked(false,.85,.85,.78)).isTrue();
        assertThat(GrowthHubMemoryGuard.blocked(true,.82,.85,.78)).isTrue();
        assertThat(GrowthHubMemoryGuard.blocked(true,.78,.85,.78)).isFalse();
        assertThat(GrowthHubMemoryGuard.blocked(false,.89,.90,.85)).isFalse();
        assertThat(GrowthHubMemoryGuard.blocked(false,.90,.90,.85)).isTrue();
        assertThat(GrowthHubMemoryGuard.blocked(true,.86,.90,.85)).isTrue();
        assertThat(GrowthHubMemoryGuard.blocked(true,.85,.90,.85)).isFalse();
    }
    @Test void exposesMeasurementsWithoutProviderCalls() {
        var s=new GrowthHubMemoryGuard().snapshot();
        assertThat(s.limitBytes()).isPositive();
        assertThat(s.usedBytes()).isNotNegative();
        assertThat(s.heapMaxBytes()).isPositive();
        assertThat(s.threads()).isPositive();
        assertThat(s.gcCollections()).isNotNegative();
    }
}
