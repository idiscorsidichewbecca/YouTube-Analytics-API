package it.chewbecca.youtubeanalytics.growthhub;

import org.junit.jupiter.api.Test;
import java.time.*;
import static org.assertj.core.api.Assertions.*;
import static it.chewbecca.youtubeanalytics.growthhub.GrowthHubStore.Schedule;

class GrowthHubCoordinatorTest {
    @Test void adminTestsReuseOpenWeekAndLeaseIndependentStepsSequentially() throws InterruptedException {
        var clock=Clock.fixed(Instant.parse("2026-12-11T14:00:00Z"),ZoneOffset.UTC);
        var store=org.mockito.Mockito.mock(GrowthHubStore.class);
        var memory=org.mockito.Mockito.mock(GrowthHubMemoryGuard.class);
        org.mockito.Mockito.when(store.schedulingAllowed()).thenReturn(true);
        org.mockito.Mockito.when(memory.available()).thenReturn(true);
        org.mockito.Mockito.when(memory.lightAvailable()).thenReturn(true);
        var key=LocalDate.of(2026,12,7);
        var week=new GrowthHubStore.Week("week",key,OffsetDateTime.parse("2026-12-07T09:10+01:00"),
                OffsetDateTime.parse("2026-12-13T19:00+01:00"),"PARTIAL","channel",
                OffsetDateTime.parse("2027-01-04T09:10+01:00"),OffsetDateTime.parse("2026-12-14T09:00+01:00"),
                OffsetDateTime.parse("2026-12-14T12:00+01:00"),OffsetDateTime.parse("2026-12-15T09:00+01:00"));
        org.mockito.Mockito.when(store.openDiscoveryWeek(key)).thenReturn(java.util.Optional.of(week));
        org.mockito.Mockito.when(store.week("week")).thenReturn(week);
        var hub=new GrowthHubCoordinator(store,null,null,null,null,memory,clock,true,null,null,null,null,null,null);
        try {
            var run=hub.requestTest("ALL");
            for(int i=0;i<200&&!"WAITING_RUNNER".equals(hub.testStatus().steps().get(1).state());i++)Thread.sleep(10);
            assertThat(hub.testStatus().steps().getFirst().state()).isEqualTo("REUSED");
            org.mockito.Mockito.when(memory.lightAvailable()).thenReturn(false);
            assertThat(hub.claimTest("THUMBNAILS")).containsEntry("claimed",false);
            assertThatThrownBy(()->hub.claimTest("RECENT")).hasMessageContaining("MEMORY_PRESSURE");
            org.mockito.Mockito.when(memory.lightAvailable()).thenReturn(true);
            assertThat(hub.claimTest("RECENT")).containsEntry("claimed",true);
            assertThat(hub.claimTest("RECENT")).containsEntry("claimed",false);
            assertThat(hub.claimTest("MID")).containsEntry("claimed",false);
            assertThatThrownBy(()->hub.requestTest("THUMBNAILS")).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            hub.finishTest(run.id(),"RECENT",false,"Provider non disponibile");
            assertThat(hub.claimTest("MID")).containsEntry("claimed",true);
            hub.finishTest(run.id(),"MID",true,"0 candidati");
            assertThat(hub.claimTest("HISTORICAL")).containsEntry("claimed",true);
            hub.finishTest(run.id(),"HISTORICAL",true,"0 candidati");
            assertThat(hub.claimTest("THUMBNAILS")).containsEntry("claimed",false);
            assertThat(hub.claimTest("RESULTS")).containsEntry("claimed",true);
            hub.finishTest(run.id(),"RESULTS",true,"0 risultati");
            assertThat(hub.testStatus().steps()).noneMatch(s->java.util.Set.of("QUEUED","WAITING_RUNNER","RUNNING").contains(s.state()));
            org.mockito.Mockito.verify(store).repairOpenWeekCalendar(key);
            assertThatThrownBy(()->hub.requestTest("THUMBNAILS")).hasMessageContaining("Automazione sconosciuta");
            var second=hub.requestTest("RESULTS");
            for(int i=0;i<200&&!"WAITING_RUNNER".equals(hub.testStatus().steps().get(1).state());i++)Thread.sleep(10);
            assertThatThrownBy(()->hub.cancelTest(run.id())).hasMessageContaining("Test non corrente");
            assertThat(hub.cancelTest(second.id()).steps().get(1).state()).isEqualTo("CANCELLED");
            assertThat(hub.claimTest("THUMBNAILS")).containsEntry("claimed",false);
        } finally {hub.stop();}
    }

    @Test void instagramOperationsHaveExplicitOwners() {
        for(String kind:java.util.List.of("IG_COMMENT_REPLY","IG_COMMENT_HIDE","IG_CAPTION_EDIT")){
            for(String member:java.util.List.of("simone","matteo-galli","filippo","pietro","nicola","matteo-segalla")){
                assertThat(GrowthHubCoordinator.supportsAction(member,kind))
                    .isEqualTo(kind.equals("IG_CAPTION_EDIT")?member.equals("simone"):member.equals("matteo-galli"));
            }
        }
        var hide=new GrowthHubInstagram.Draft("draft","12345","12346","12347","HIDE","spam","Nascondi questo commento (senza eliminarlo)");
        var input=GrowthHubCoordinator.instagramInput(hide,"Spam verificato");
        assertThat(input.kind()).isEqualTo("IG_COMMENT_HIDE");
        assertThat(input.targetId()).isEqualTo("12347");
        assertThat(input.key()).isEqualTo("ig-comment:12347");
    }
    @Test void communitySlotsAreSharedAndPriorWeekActiveWorkConsumesCapacity() {
        assertThat(GrowthHubStore.communityRemaining(15,15,0,0)).isZero();
        assertThat(GrowthHubStore.communityRemaining(21,4,0,0)).isEqualTo(5);
        assertThat(GrowthHubStore.communityRemaining(0,0,10,15)).isEqualTo(5);
        assertThat(GrowthHubStore.communityRemaining(0,0,20,20)).isZero();
        assertThat(GrowthHubStore.communityRemaining(0,0,0,0)).isEqualTo(30);
        assertThat(GrowthHubStore.proposalLimit("matteo-galli")).isEqualTo(45);
    }
    @Test void onlyGalliCanEditReplyTasksAndTextIsValidated() {
        for(var kind:java.util.List.of("COMMENT_REPLY","IG_COMMENT_REPLY")){
            assertThat(GrowthHubStore.editableReply("matteo-galli",kind)).isTrue();
            assertThat(GrowthHubStore.editableReply("simone",kind)).isFalse();
            assertThat(GrowthHubStore.editableReply("nicola",kind)).isFalse();
        }
        assertThat(GrowthHubStore.editableReply("matteo-galli","IG_COMMENT_HIDE")).isFalse();
        assertThat(GrowthHubStore.editableReply("matteo-galli","VIDEO_TITLE")).isFalse();
        assertThat(GrowthHubStore.validateEditedReply("IG_COMMENT_REPLY","  Risposta nuova!  ","Originale")).isEqualTo("Risposta nuova!");
        for(String invalid:java.util.List.of(" ","Originale","x".repeat(1001))){
            assertThatThrownBy(()->GrowthHubStore.validateEditedReply("IG_COMMENT_REPLY",invalid,"Originale"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        }
        assertThatThrownBy(()->GrowthHubStore.validateEditedReply("COMMENT_REPLY","x".repeat(2001),"Originale"))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
    @Test void rolePolicyAllowsOnlyExecutableAssignedActions() {
        for(String member:java.util.List.of("simone","matteo-galli","nicola"))
            assertThat(GrowthHubCoordinator.supportsAction(member,"VIDEO_DESCRIPTION")).isTrue();
        assertThat(GrowthHubCoordinator.supportsAction("matteo-galli","COMMENT_REPLY")).isTrue();
        assertThat(GrowthHubCoordinator.supportsAction("matteo-segalla","VIDEO_TITLE")).isFalse();
        assertThat(GrowthHubCoordinator.supportsAction("matteo-segalla","VIDEO_DESCRIPTION")).isFalse();
        assertThat(GrowthHubCoordinator.supportsAction("pietro","COMMENT_REPLY")).isFalse();
        assertThat(GrowthHubCoordinator.supportsAction("pietro","VIDEO_TITLE")).isFalse();
        assertThat(GrowthHubCoordinator.supportsAction("filippo","VIDEO_TITLE")).isFalse();
        assertThat(GrowthHubCoordinator.supportsAction("filippo","VIDEO_DESCRIPTION")).isFalse();
        assertThat(GrowthHubCoordinator.supportsAction("filippo","COMMENT_REPLY")).isFalse();
        assertThat(GrowthHubCoordinator.supportsAction("nicola","MANUAL")).isFalse();
    }
    @Test void thumbnailApprovalIsRetired() {
        assertThat(GrowthHubCoordinator.supportsAction("filippo","VIDEO_THUMBNAIL")).isFalse();
        for(String member:java.util.List.of("simone","matteo-galli","matteo-segalla","nicola","pietro"))
            assertThat(GrowthHubCoordinator.supportsAction(member,"VIDEO_THUMBNAIL")).isFalse();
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
    @Test void doubledAudienceAndDoubledViewsKeepTheSameNormalizedPerformance(){
        var before=new GrowthHubChannelScore.Audience(1000,1000,1000);
        var after=new GrowthHubChannelScore.Audience(2000,2000,2000);
        var category=GrowthHubChannelScore.normalized("views","Visualizzazioni","per 1000",100000d,200000d,before,after,false);
        assertThat(category).containsEntry("before",100000d).containsEntry("after",100000d)
                .containsEntry("change",0d).containsEntry("score",5d);
    }
    @Test void equalSubscriberGainsDoNotMeanEqualGrowth(){
        var before=new GrowthHubChannelScore.Audience(1000,1200,1100);
        var after=new GrowthHubChannelScore.Audience(2000,2200,2100);
        assertThat(GrowthHubChannelScore.normalized("subscribers","Crescita","percentuale",200d,200d,before,after,true))
                .containsEntry("before",20d).containsEntry("after",10d).containsEntry("change",-50d);
    }
    @Test void dailyAudienceReconstructionUsesAverageExposure(){
        var result=GrowthHubChannelScore.audience(130L,java.util.List.of(10L,20L));
        assertThat(result.start()).isEqualTo(100L);
        assertThat(result.end()).isEqualTo(130L);
        assertThat(result.average()).isEqualTo(112.5d);
        assertThatThrownBy(()->GrowthHubChannelScore.audience(10L,java.util.List.of(20L))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void missingAudienceNeverFallsBackToAbsoluteGrowth(){
        assertThat(GrowthHubChannelScore.normalized("views","Visualizzazioni","per 1000",100d,1000d,null,null,false))
                .doesNotContainKeys("score","change").containsEntry("totalAfter",1000d);
    }
    @Test void playlistPreviewIncludesExactApprovedVisibilityAndDescription(){
        var p=new it.chewbecca.youtubeanalytics.performance.GrowthChannelChanges.Preview("draft","PLAYLIST_CREATE",
            java.util.Map.of("title","Ahsoka","description","Video su Ahsoka","privacy","private"),"unused","unused");
        var input=GrowthHubCoordinator.changeInput(p,"Organizza i contenuti pertinenti");
        assertThat(input.afterText()).contains("Ahsoka","private","Video su Ahsoka");
        assertThat(input.kind()).isEqualTo("PLAYLIST_CREATE");
    }
    @Test void mondayCollectionAndSundayExecutionUseItalianTime() {
        var schedule = new Schedule(1, LocalTime.of(9,10), LocalTime.of(19,0), true,1);
        var key=GrowthHubCoordinator.weekKey(LocalDate.of(2026,12,13));
        assertThat(key).isEqualTo(LocalDate.of(2026,12,7));
        assertThat(GrowthHubCoordinator.scheduledAt(key,schedule)).isEqualTo(OffsetDateTime.parse("2026-12-07T09:10:00+01:00"));
        var execution=GrowthHubCoordinator.executionAt(key,schedule);
        assertThat(execution).isEqualTo(OffsetDateTime.parse("2026-12-13T19:00:00+01:00"));
        assertThat(GrowthHubCoordinator.approvalExpiry(execution)).isEqualTo(OffsetDateTime.parse("2026-12-14T09:00:00+01:00"));
    }
    @Test void executionStaysClosedUntilTheNextCollection() {
        var schedule=new Schedule(1,LocalTime.of(9,10),LocalTime.of(19,0),true,1);
        assertThat(GrowthHubCoordinator.openReportSlot(ZonedDateTime.parse("2026-12-13T18:59:00+01:00"),schedule))
                .contains(LocalDate.of(2026,12,7));
        assertThat(GrowthHubCoordinator.openReportSlot(ZonedDateTime.parse("2026-12-13T19:00:00+01:00"),schedule)).isEmpty();
        assertThat(GrowthHubCoordinator.openReportSlot(ZonedDateTime.parse("2026-12-14T09:00:00+01:00"),schedule)).isEmpty();
        assertThat(GrowthHubCoordinator.openReportSlot(ZonedDateTime.parse("2026-12-14T09:10:00+01:00"),schedule))
                .contains(LocalDate.of(2026,12,14));
    }
    @Test void executionAndExpiryUseLocalTimeAcrossDaylightSaving() {
        var schedule=new Schedule(1,LocalTime.of(9,10),LocalTime.of(19,0),true,1);
        var execution=GrowthHubCoordinator.executionAt(LocalDate.of(2027,3,22),schedule);
        assertThat(execution).isEqualTo(OffsetDateTime.parse("2027-03-28T19:00:00+02:00"));
        assertThat(GrowthHubCoordinator.approvalExpiry(execution)).isEqualTo(OffsetDateTime.parse("2027-03-29T09:00:00+02:00"));
    }
    @Test void onlyEditorialBatchRemains() {
        var schedule=new Schedule(1, LocalTime.of(9,10), LocalTime.of(19,0),true,1);
        var key=LocalDate.of(2026,12,14);
        var week=new GrowthHubStore.Week("week",key,GrowthHubCoordinator.scheduledAt(key,schedule),
                GrowthHubCoordinator.executionAt(key,schedule),"READY","channel",
                OffsetDateTime.parse("2027-01-14T09:00:00+01:00"));
        assertThat(GrowthHubCoordinator.taskExecutionAt(week,"VIDEO_TITLE")).isEqualTo(OffsetDateTime.parse("2026-12-20T19:00:00+01:00"));
        assertThat(GrowthHubCoordinator.taskApprovalExpiry(week,"VIDEO_TITLE")).isEqualTo(OffsetDateTime.parse("2026-12-21T09:00:00+01:00"));
        assertThatThrownBy(()->GrowthHubCoordinator.taskExecutionAt(week,"VIDEO_THUMBNAIL")).isInstanceOf(IllegalArgumentException.class);
        assertThat(GrowthHubStore.proposalLimit("filippo")).isZero();
        assertThat(GrowthHubStore.proposalLimit("matteo-segalla")).isZero();
        for(String member:java.util.List.of("simone","nicola"))
            assertThat(GrowthHubStore.proposalLimit(member)).isEqualTo(15);
        assertThat(GrowthHubStore.proposalLimit("matteo-galli")).isEqualTo(45);
        assertThat(GrowthHubStore.laneLimit("matteo-galli")).isEqualTo(15);
        assertThat(GrowthHubStore.proposalLane("matteo-galli","video:123")).isEqualTo("EDITORIAL");
        assertThat(GrowthHubStore.proposalLane("matteo-galli","comment:123")).isEqualTo("YOUTUBE_COMMUNITY");
        assertThat(GrowthHubStore.proposalLane("matteo-galli","ig-comment:123")).isEqualTo("INSTAGRAM_COMMUNITY");
        assertThat(GrowthHubStore.laneLimit("filippo")).isZero();
        assertThat(GrowthHubStore.laneLimit("matteo-segalla")).isZero();
    }
    @Test void quotaRetryUsesEditorialDay() {
        var editorial=OffsetDateTime.parse("2026-12-20T19:00:00+01:00");
        assertThat(GrowthHubCoordinator.nextLaneRetry(editorial,OffsetDateTime.parse("2026-12-21T09:00:00+01:00"),"VIDEO_TITLE"))
                .isEqualTo(OffsetDateTime.parse("2026-12-27T19:00:00+01:00"));
    }

    @org.junit.jupiter.api.Test
    void adminCalendarUsesConfiguredDaysAndPreservesWeekSnapshots() {
        var schedule=new Schedule(1,LocalTime.of(9,10),LocalTime.of(18,30),true,1,
                6,7,LocalTime.of(10,0),2,LocalTime.of(13,0),3,LocalTime.of(8,0));
        assertThat(GrowthHubCoordinator.validSchedule(schedule)).isTrue();
        var key=LocalDate.of(2026,12,14);
        var due=GrowthHubCoordinator.executionAt(key,schedule);
        assertThat(due).isEqualTo(OffsetDateTime.parse("2026-12-19T18:30:00+01:00"));
        var week=new GrowthHubStore.Week("week",key,GrowthHubCoordinator.scheduledAt(key,schedule),due,"READY","channel",due.plusDays(28),
                GrowthHubCoordinator.followingSlot(due,schedule.editorialExpiryDay(),schedule.editorialExpiryTime()),null,null);
        assertThat(GrowthHubCoordinator.taskApprovalExpiry(week,"VIDEO_TITLE")).isEqualTo(OffsetDateTime.parse("2026-12-20T10:00:00+01:00"));
    }

    @org.junit.jupiter.api.Test
    void adminCalendarIgnoresRetiredThumbnailDay() {
        var schedule=new Schedule(1,LocalTime.of(9,10),LocalTime.of(18,30),true,1,
                7,1,LocalTime.of(9,0),7,LocalTime.NOON,2,LocalTime.of(9,0));
        assertThat(GrowthHubCoordinator.validSchedule(schedule)).isTrue();
    }
}

