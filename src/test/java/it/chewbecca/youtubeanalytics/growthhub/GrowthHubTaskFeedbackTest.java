package it.chewbecca.youtubeanalytics.growthhub;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.time.OffsetDateTime;
import static org.assertj.core.api.Assertions.assertThat;

class GrowthHubTaskFeedbackTest {
    private static final OffsetDateTime APPROVED_AT=OffsetDateTime.parse("2026-12-13T16:00:00+01:00");

    @Test void approvalIsNotSuccess() {
        var f=GrowthHubTaskFeedback.of("VIDEO_TITLE","APPROVED",APPROVED_AT,null);
        assertThat(f.approvalStatus()).isEqualTo("APPROVED");
        assertThat(f.executionStatus()).isEqualTo("SCHEDULED");
    }

    @Test void successfulAndFailedChangesRetainApproval() {
        var ok=GrowthHubTaskFeedback.of("VIDEO_TITLE","APPLIED",APPROVED_AT,"APPLIED");
        var fail=GrowthHubTaskFeedback.of("VIDEO_TITLE","FAILED",APPROVED_AT,"QUOTA");
        assertThat(ok.approvalStatus()).isEqualTo("APPROVED");
        assertThat(ok.executionStatus()).isEqualTo("SUCCEEDED");
        assertThat(ok.label()).isEqualTo("Modifica effettuata");
        assertThat(fail.approvalStatus()).isEqualTo("APPROVED");
        assertThat(fail.executionStatus()).isEqualTo("FAILED");
        assertThat(fail.message()).contains("Quota API YouTube");
        assertThat(fail.attentionRequired()).isTrue();
    }

    @Test void uncertainWritesAndDryRunsAreNotSuccess() {
        var unknown=GrowthHubTaskFeedback.of("COMMENT_REPLY","UNKNOWN",APPROVED_AT,"INTERRUPTED");
        var simulation=GrowthHubTaskFeedback.of("COMMENT_REPLY","DRY_RUN",APPROVED_AT,"WOULD_PUBLISH");
        assertThat(unknown.executionStatus()).isEqualTo("NEEDS_REVIEW");
        assertThat(unknown.attentionRequired()).isTrue();
        assertThat(simulation.executionStatus()).isEqualTo("SIMULATED");
        assertThat(simulation.message()).contains("Nessuna nuova modifica");
    }

    @Test void expiredTasksPreserveWhetherApproved() {
        assertThat(GrowthHubTaskFeedback.of("VIDEO_TITLE","EXPIRED",null,"WINDOW_EXPIRED").approvalStatus()).isEqualTo("PENDING");
        assertThat(GrowthHubTaskFeedback.of("VIDEO_TITLE","EXPIRED",APPROVED_AT,"WINDOW_EXPIRED").approvalStatus()).isEqualTo("APPROVED");
    }

    @Test void manualThumbnailReviewIsNotAnExternalWrite() {
        var f=GrowthHubTaskFeedback.of("MANUAL","DONE",APPROVED_AT,null);
        assertThat(f.executionStatus()).isEqualTo("COMPLETED");
        assertThat(f.message()).contains("responsabile");
    }

    @Test void feedbackIsExposedInTaskJson() {
        var task=new GrowthHubStore.Task("id","week","nicola","VIDEO_TITLE","video","title","reason",
                "before","after","source",1,"A","FAILED",3,null,null,null,"QUOTA",null,null,null,null);
        var result=new ObjectMapper().valueToTree(task);
        assertThat(result.path("feedback").path("approvalStatus").asText()).isEqualTo("APPROVED");
        assertThat(result.path("feedback").path("executionStatus").asText()).isEqualTo("FAILED");
    }
}
