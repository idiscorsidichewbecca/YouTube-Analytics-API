package it.chewbecca.youtubeanalytics.growthhub;

import java.time.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.springframework.jdbc.core.JdbcTemplate;

class IdleSchedulingTest {
    @Test void sleepingUntilReportQueueOrHourlyReconciliation() {
        var clock=Clock.fixed(Instant.parse("2027-01-04T08:00:00Z"),ZoneOffset.UTC);
        var store=mock(GrowthHubStore.class);
        when(store.schedule()).thenReturn(new GrowthHubStore.Schedule(1, LocalTime.of(9,10),LocalTime.of(19,0),true,1));
        when(store.schedulingAllowed()).thenReturn(true);
        var hub=new GrowthHubCoordinator(store,null,null,null,null,mock(GrowthHubMemoryGuard.class),clock,true,null,null,null,null,null,null);
        hub.safeTick();
        assertFalse(hub.needsCheck(clock.instant().plusSeconds(599)));
        assertTrue(hub.needsCheck(clock.instant().plusSeconds(600)));
        assertTrue(hub.needsCheck(clock.instant().plusSeconds(3600)));
        when(store.hasQueueChange()).thenReturn(true);
        assertTrue(hub.needsCheck(clock.instant()));
        hub.stop();
    }
    @Test void idlePushWorkerDoesNotReadDatabaseAgain() {
        var store=mock(GrowthHubStore.class);
        var db=mock(JdbcTemplate.class);
        when(store.hubDatabase()).thenReturn(db);
        when(store.schedule()).thenReturn(new GrowthHubStore.Schedule(1,LocalTime.NOON,LocalTime.of(19,0),true,1));
        var push=new HubPush(store,null,Clock.fixed(Instant.parse("2027-01-01T10:00:00Z"),ZoneOffset.UTC),null);
        push.checkLocal();
        verify(store).schedule();
        clearInvocations(db);
        push.checkLocal();
        verifyNoInteractions(db);
        push.stop();
    }
}
