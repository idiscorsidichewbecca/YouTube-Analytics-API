package it.chewbecca.youtubeanalytics.growthhub;

import org.junit.jupiter.api.Test;
import java.time.*;
import static org.assertj.core.api.Assertions.*;
import static it.chewbecca.youtubeanalytics.growthhub.GrowthHubStore.Schedule;

class GrowthHubCoordinatorTest {
    @Test void rolePolicyAllowsOnlyExecutableAssignedActions() {
        for(String member:java.util.List.of("simone","matteo-galli","matteo-segalla","nicola"))
            assertThat(GrowthHubCoordinator.supportsAction(member,"VIDEO_DESCRIPTION")).isTrue();
        assertThat(GrowthHubCoordinator.supportsAction("matteo-galli","COMMENT_REPLY")).isTrue();
        assertThat(GrowthHubCoordinator.supportsAction("pietro","COMMENT_REPLY")).isFalse();
        assertThat(GrowthHubCoordinator.supportsAction("pietro","VIDEO_TITLE")).isFalse();
        assertThat(GrowthHubCoordinator.supportsAction("filippo","VIDEO_TITLE")).isFalse();
        assertThat(GrowthHubCoordinator.supportsAction("filippo","VIDEO_DESCRIPTION")).isFalse();
        assertThat(GrowthHubCoordinator.supportsAction("filippo","COMMENT_REPLY")).isFalse();
        assertThat(GrowthHubCoordinator.supportsAction("nicola","MANUAL")).isFalse();
    }
    @Test void newActionsAreOwnedByGalliAndNeverByAdvisoryProfiles() {
        for(String kind:java.util.List.of("PLAYLIST_CREATE","PLAYLIST_ADD","PLAYLIST_MOVE","LOCALIZATION_ADD","CAPTION_ADD")){
            assertThat(GrowthHubCoordinator.supportsAction("matteo-galli",kind)).isTrue();
            for(String member:java.util.List.of("nicola","simone","matteo-segalla","filippo","pietro"))
                assertThat(GrowthHubCoordinator.supportsAction(member,kind)).isFalse();
        }
    }
    @Test void ratingUsesRelativeChangeAndBounds(){
        assertThat(GrowthHubChannelScore.rating(0)).isEqualTo(5);
        assertThat(GrowthHubChannelScore.rating(20)).isEqualTo(6);
        assertThat(GrowthHubChannelScore.rating(-20)).isEqualTo(4);
        assertThat(GrowthHubChannelScore.rating(200)).isEqualTo(10);
        assertThat(GrowthHubChannelScore.rating(-100)).isEqualTo(1);
        assertThat(GrowthHubChannelScore.category("views","Visualizzazioni",null,100d)).doesNotContainKey("score");
    }
    @Test void playlistPreviewIncludesExactApprovedVisibilityAndDescription(){
        var p=new it.chewbecca.youtubeanalytics.performance.GrowthChannelChanges.Preview("draft","PLAYLIST_CREATE",
            java.util.Map.of("title","Ahsoka","description","Video su Ahsoka","privacy","private"),"unused","unused");
        var input=GrowthHubCoordinator.changeInput(p,"Organizza i contenuti pertinenti");
        assertThat(input.afterText()).contains("Ahsoka","private","Video su Ahsoka");
        assertThat(input.kind()).isEqualTo("PLAYLIST_CREATE");
    }
    @Test void defaultScheduleUsesRomeAndNextDayExecution() {
        var schedule = new Schedule(7, LocalTime.of(15,0), LocalTime.of(7,0), true,1);
        var key = GrowthHubCoordinator.weekKey(LocalDate.of(2026,12,13));
        assertThat(key).isEqualTo(LocalDate.of(2026,12,7));
        assertThat(GrowthHubCoordinator.scheduledAt(key,schedule)).isEqualTo(OffsetDateTime.parse("2026-12-13T15:00:00+01:00"));
        assertThat(GrowthHubCoordinator.executionAt(key,schedule)).isEqualTo(OffsetDateTime.parse("2026-12-14T07:00:00+01:00"));
    }
    @Test void lateApprovalQueuesNextMonday() {
        var schedule = new Schedule(7, LocalTime.of(15,0), LocalTime.of(7,0), true,1);
        assertThat(GrowthHubCoordinator.nextExecution(OffsetDateTime.parse("2026-12-14T09:00:00+01:00"),schedule))
                .isEqualTo(OffsetDateTime.parse("2026-12-21T07:00:00+01:00"));
        assertThat(GrowthHubCoordinator.nextExecution(OffsetDateTime.parse("2026-12-13T23:00:00+01:00"),schedule))
                .isEqualTo(OffsetDateTime.parse("2026-12-14T07:00:00+01:00"));
    }
    @Test void wednesdayReportRunsFollowingMondayAtNineteen() {
        var schedule=new Schedule(3,LocalTime.of(17,0),LocalTime.of(19,0),true,1);
        var key=LocalDate.of(2026,12,7);
        assertThat(GrowthHubCoordinator.scheduledAt(key,schedule)).isEqualTo(OffsetDateTime.parse("2026-12-09T17:00:00+01:00"));
        assertThat(GrowthHubCoordinator.executionAt(key,schedule)).isEqualTo(OffsetDateTime.parse("2026-12-14T19:00:00+01:00"));
        assertThat(GrowthHubCoordinator.nextExecution(OffsetDateTime.parse("2026-12-14T19:01:00+01:00"),schedule))
            .isEqualTo(OffsetDateTime.parse("2026-12-21T19:00:00+01:00"));
    }
    @Test void summerScheduleUsesDaylightSaving() {
        var schedule = new Schedule(7, LocalTime.of(15,0), LocalTime.of(7,0), true,1);
        var key = GrowthHubCoordinator.weekKey(LocalDate.of(2027,7,4));
        assertThat(GrowthHubCoordinator.scheduledAt(key,schedule)).isEqualTo(OffsetDateTime.parse("2027-07-04T15:00:00+02:00"));
        assertThat(GrowthHubCoordinator.executionAt(key,schedule)).isEqualTo(OffsetDateTime.parse("2027-07-05T07:00:00+02:00"));
    }
}
