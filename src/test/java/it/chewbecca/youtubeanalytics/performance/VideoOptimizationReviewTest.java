package it.chewbecca.youtubeanalytics.performance;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VideoOptimizationReviewTest {
    @Test
    void aSingleHubThumbnailIsOnlyExecutableAsApprovedOptionC() {
        var repository = mock(VideoOptimizationRepository.class);
        var advisor = mock(PerformanceAdvisor.class);
        var service = new VideoOptimizationService(repository, advisor, null, null, null, null,
                new ObjectMapper(), Clock.systemUTC(), new SimpleMeterRegistry(), false);
        var applied = Instant.parse("2026-12-09T12:00:00Z");
        var hash = "SHA-256 ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        var draft = new VideoOptimizationRepository.Draft("single", "owner", "ABCDEFGHIJK", "THUMBNAIL",
                "APPLIED", 1, "motivazione", "prima", hash, applied, applied, null, "[\"" + hash + "\"]");
        byte[] image = {'a', 'b', 'c'};
        when(advisor.channel()).thenReturn("owner");
        when(repository.draft("owner", draft.id())).thenReturn(draft);

        assertThat(service.preview(draft.id()).confirmations()).containsExactly("CONFERMO THUMBNAIL single REV 1 C");
        assertThat(service.applyDashboardThumbnail(draft.id(), 1, "C", hash, image, false).status())
                .isEqualTo("ALREADY_APPLIED");
        assertThatThrownBy(() -> service.applyDashboardThumbnail(draft.id(), 1, "A", hash, image, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.apply(draft.id(), 1, "C", "CONFERMO THUMBNAIL single REV 1 C", false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(VideoOptimizationService.thumbnailOptionIndex(3, "C")).isEqualTo(2);
    }

    @Test
    void partialThumbnailPreservesItsLetterAndRejectsAnUnattachedOption() {
        var repository = mock(VideoOptimizationRepository.class);
        var advisor = mock(PerformanceAdvisor.class);
        var service = new VideoOptimizationService(repository, advisor, null, null, null, null,
                new ObjectMapper(), Clock.systemUTC(), new SimpleMeterRegistry(), false);
        var at = Instant.parse("2026-12-09T12:00:00Z");
        var hash = "SHA-256 ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        var draft = new VideoOptimizationRepository.Draft("partial", "owner", "ABCDEFGHIJK", "THUMBNAIL",
                "APPLIED", 1, "motivazione", "prima", hash, at, at, null,
                "{\"B\":\"" + hash + "\",\"C\":\"second-hash\"}");
        when(advisor.channel()).thenReturn("owner");
        when(repository.draft("owner", draft.id())).thenReturn(draft);
        byte[] image = {'a', 'b', 'c'};

        assertThat(service.preview(draft.id()).thumbnailOptions()).containsOnlyKeys("B","C");
        assertThat(service.preview(draft.id()).confirmations()).containsExactly(
                "CONFERMO THUMBNAIL partial REV 1 B", "CONFERMO THUMBNAIL partial REV 1 C");
        assertThat(service.applyDashboardThumbnail(draft.id(), 1, "B", hash, image, false).status())
                .isEqualTo("ALREADY_APPLIED");
        assertThatThrownBy(() -> service.applyDashboardThumbnail(draft.id(), 1, "A", hash, image, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void groupsChangesOnTheSameDayAndMarksOverlapWithAnEarlierChange() {
        var repository = mock(VideoOptimizationRepository.class);
        var advisor = mock(PerformanceAdvisor.class);
        var clock = Clock.fixed(Instant.parse("2026-11-26T12:00:00Z"), ZoneOffset.UTC);
        var service = new VideoOptimizationService(repository, advisor, null, null, null, null,
                new ObjectMapper(), clock, null, true);
        var title = draft("title", "TITLE", "2026-11-25T10:00:00Z");
        var thumbnail = draft("thumbnail", "THUMBNAIL", "2026-11-25T10:01:00Z");
        var previous = draft("older", "DESCRIPTION", "2026-11-23T10:00:00Z");
        when(advisor.channel()).thenReturn("owner");
        when(advisor.lastConservativeDay()).thenReturn(LocalDate.parse("2026-11-23"));
        when(repository.applied("owner", Instant.parse("2026-09-27T12:00:00Z")))
                .thenReturn(List.of(thumbnail, title, previous));
        when(repository.draft("owner", thumbnail.id())).thenReturn(thumbnail);

        var result = service.reviewRecent(1, 1, false);

        assertThat(result.total()).isEqualTo(2);
        assertThat(result.hasNext()).isTrue();
        var intervention = result.items().getFirst();
        assertThat(intervention.changes()).extracting(VideoOptimizationService.Change::action)
                .containsExactly("TITLE", "THUMBNAIL");
        assertThat(intervention.overlappingChangeIds()).containsExactly("older");
        assertThat(intervention.comparison().status()).isEqualTo("WAITING_FOR_DATA");
        assertThat(intervention.comparison().before().to()).isEqualTo(LocalDate.parse("2026-11-24"));
        assertThat(intervention.comparison().after().from()).isEqualTo(LocalDate.parse("2026-11-26"));
    }

    private static VideoOptimizationRepository.Draft draft(String id, String action, String timestamp) {
        var applied = Instant.parse(timestamp);
        return new VideoOptimizationRepository.Draft(id, "owner", "ABCDEFGHIJK", action, "APPLIED", 1,
                "motivazione", "prima", "dopo", applied, applied, null, "[]");
    }
}
