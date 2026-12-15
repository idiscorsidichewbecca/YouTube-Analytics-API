package it.chewbecca.youtubeanalytics.instagram;

import com.fasterxml.jackson.databind.ObjectMapper;
import db.migration.V17__quiz_reservations_and_template;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class InstagramQuizManualTest {
    private InstagramQuizService service;
    private YouTubeQuizCalendar calendar;
    private Clock clock;
    private TransactionTemplate tx;
    private final Instant start=Instant.parse("2026-11-26T22:28:00Z");
    private final InstagramQuizService.QuizInput entry=new InstagramQuizService.QuizInput(
            "CANON","Quale dettaglio viene rivelato nel romanzo?","Una risposta verificabile sufficientemente lunga.","Romanzo di esempio, capitolo 12");

    private final InstagramWakeups wakeups = new InstagramWakeups();
    private JdbcTemplate db;
    @BeforeEach void init() throws Exception{
        var ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V8__instagram_quiz.sql")).execute(ds);
        try(var connection=ds.getConnection()){V17__quiz_reservations_and_template.apply(connection);}
        var graph=mock(InstagramGraphClient.class);
        when(graph.account()).thenReturn("test-account");
        calendar=mock(YouTubeQuizCalendar.class);
        when(calendar.snapshot()).thenReturn(List.of());
        clock=mock(Clock.class);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(clock.instant()).thenReturn(start);
        db=new JdbcTemplate(ds);
        service=new InstagramQuizService(db,graph,clock,new ObjectMapper(),calendar,true,wakeups);
        tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
    }

    @Test void cleanupRetainsStatisticsAndProtectsScheduledMedia(){
        var draft=service.prepareManual(entry,"NOW",null);
        service.stage(draft.id(),1,new byte[]{1},null);
        var cleanup=new InstagramImageCleanup(db,clock,mock(it.chewbecca.youtubeanalytics.growthhub.StudioPerformance.class));
        db.update("update ig_quiz_story set status='SCHEDULED'");
        when(clock.instant()).thenReturn(start.plus(Duration.ofDays(20)));
        cleanup.clean();
        assertThat(db.queryForObject("select image_data from ig_quiz_story",String.class)).isNotNull();
        db.update("update ig_quiz_story set status='PUBLISHED',published_at=?,reach_count=42",
                OffsetDateTime.now(clock).minusHours(47));
        cleanup.clean();
        assertThat(db.queryForObject("select image_data from ig_quiz_story",String.class)).isNotNull();
        when(clock.instant()).thenReturn(start.plus(Duration.ofDays(21)));
        cleanup.clean();
        assertThat(db.queryForObject("select image_data from ig_quiz_story",String.class)).isNull();
        assertThat(db.queryForObject("select reach_count from ig_quiz_story",Integer.class)).isEqualTo(42);
    }

    @Test void cleanupOnlyClearsImagesOfEntirelyExpiredDrafts(){
        var draft=service.prepareManual(entry,"NOW",null);
        service.stage(draft.id(),1,new byte[]{1},null);
        var cleanup=new InstagramImageCleanup(db,clock,mock(it.chewbecca.youtubeanalytics.growthhub.StudioPerformance.class));
        when(clock.instant()).thenReturn(start.plus(Duration.ofDays(14)));
        cleanup.clean();
        assertThat(db.queryForObject("select image_data from ig_quiz_story",String.class)).isNotNull();
        when(clock.instant()).thenReturn(start.plus(Duration.ofDays(17)));
        db.update("update ig_quiz_story set publish_at=?",OffsetDateTime.now(clock).plusHours(1));
        cleanup.clean();
        assertThat(db.queryForObject("select image_data from ig_quiz_story",String.class)).isNotNull();
        when(clock.instant()).thenReturn(start.plus(Duration.ofDays(18)));
        cleanup.clean();
        assertThat(db.queryForObject("select image_data from ig_quiz_story",String.class)).isNull();
    }

    @Test void queueSleepsOnlyUntilCommitOrFallback(){
        var queue=wakeups.stories;
        assertThat(queue.due(start,()->null)).isFalse();
        tx.executeWithoutResult(t->{
            queue.invalidateAfterCommit();
            assertThat(queue.due(start.plusSeconds(5),()->{throw new AssertionError("uncommitted change");})).isFalse();
        });
        assertThat(queue.due(start.plusSeconds(10),()->OffsetDateTime.now(clock))).isTrue();
        assertThat(queue.due(start.plusSeconds(20),()->null)).isFalse();
        tx.executeWithoutResult(t->{
            queue.invalidateAfterCommit();
            t.setRollbackOnly();
        });
        assertThat(queue.due(start.plusSeconds(319),()->{throw new AssertionError("unexpected poll");})).isFalse();
        assertThat(queue.due(start.plusSeconds(320),()->OffsetDateTime.now(clock))).isTrue();
    }

    @Test void questionOnlyQueuesAtApprovalNotDraftTime(){
        var draft=service.prepareManual(entry,"NOW",null);
        assertThat(draft.quizzes().getFirst().stories()).hasSize(1);
        assertThat(draft.confirmation()).isNull();
        var staged=service.stage(draft.id(),1,new byte[]{1},null);
        assertThat(service.graphics(draft.id(),1)).hasSize(1);
        assertThat(staged.confirmation()).isNotNull();
        when(clock.instant()).thenReturn(start.plusSeconds(90));
        var scheduled=tx.execute(s->service.schedule(draft.id(),staged.confirmation()));
        var story=scheduled.quizzes().getFirst().stories().getFirst();
        assertThat(story.kind()).isEqualTo("QUESTION");
        assertThat(story.status()).isEqualTo("SCHEDULED");
        assertThat(story.publishAt().toInstant()).isEqualTo(start.plusSeconds(90));
    }

    @Test void manualPairRetainsExplicitAnswerTimeAcrossMidnight(){
        var draft=service.prepareManual(entry,"NOW","2026-11-27T10:00:00+01:00");
        assertThatThrownBy(()->service.stage(draft.id(),1,new byte[]{1},null))
                .isInstanceOf(IllegalArgumentException.class);
        var staged=service.stage(draft.id(),1,new byte[]{1},new byte[]{2});
        var scheduled=tx.execute(s->service.schedule(draft.id(),staged.confirmation()));
        assertThat(scheduled.quizzes().getFirst().stories()).hasSize(2);
        assertThat(scheduled.quizzes().getFirst().stories().get(1).publishAt().toInstant())
                .isEqualTo(Instant.parse("2026-11-27T09:00:00Z"));
    }

    @Test void staleApprovalCannotScheduleAndCalendarIsRechecked(){
        var draft=service.prepareManual(entry,"NOW",null);
        var staged=service.stage(draft.id(),1,new byte[]{1},null);
        assertThatThrownBy(()->tx.execute(s->service.schedule(draft.id(),"wrong")))
                .isInstanceOf(IllegalArgumentException.class);
        when(calendar.snapshot()).thenReturn(List.of(new YouTubeStoryWindows.Release("release",start)));
        assertThatThrownBy(()->tx.execute(s->service.schedule(draft.id(),staged.confirmation())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Conflitto");
        assertThat(service.status(draft.id()).status()).isEqualTo("DRAFT");
    }

    @Test void migrationReleasesPreviouslyCancelledReservationWithoutDeletingAudit() throws Exception {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V8__instagram_quiz.sql")).execute(ds);
        var legacy=new JdbcTemplate(ds);
        legacy.update("INSERT INTO ig_quiz_batch(id,account_id,status,revision,created_at) VALUES(?,?,'CANCELLED',?,?)","old-batch","test-account","old-revision",OffsetDateTime.ofInstant(start,ZoneOffset.UTC));
        legacy.update("INSERT INTO ig_quiz(id,batch_id,account_id,position_no,quiz_day,continuity,question,answer,source,question_hash,slot_evidence) VALUES(?,?,?,?,?,?,?,?,?,?,?)","old-quiz","old-batch","test-account",1,LocalDate.parse("2026-11-26"),entry.continuity(),entry.question(),entry.answer(),entry.source(),InstagramQuizService.hash(entry.question()),"{}");
        legacy.update("INSERT INTO ig_quiz_story(id,quiz_id,account_id,kind,publish_at,status,asset_key) VALUES(?,?,?,?,?,'CANCELLED',?)","old-story","old-quiz","test-account","QUESTION",OffsetDateTime.ofInstant(start,ZoneOffset.UTC),"asset");
        try(var connection=ds.getConnection()){V17__quiz_reservations_and_template.apply(connection);}
        assertThat(legacy.queryForObject("SELECT reservation_key FROM ig_quiz WHERE id='old-quiz'",String.class)).isEqualTo("old-quiz");
        assertThat(legacy.queryForObject("SELECT COUNT(*) FROM ig_quiz_story WHERE id='old-story'",Integer.class)).isEqualTo(1);
        var graph=mock(InstagramGraphClient.class);
        when(graph.account()).thenReturn("test-account");
        var migrated=new InstagramQuizService(legacy,graph,clock,new ObjectMapper(),calendar,true,wakeups);
        var legacyTx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        var recreated=legacyTx.execute(s->migrated.prepareManual(entry,"NOW",null));
        assertThat(recreated.id()).isNotEqualTo("old-batch");
        assertThat(migrated.status("old-batch").status()).isEqualTo("CANCELLED");
    }

    @Test void fullyCancelledQuizReleasesDateAndQuestionButRetainsAudit(){
        var first=tx.execute(s->service.prepareManual(entry,"NOW",null));
        var cancelled=tx.execute(s->service.cancel(first.id(),"ANNULLA QUIZ "+first.id()));
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(service.history(1)).isEmpty();
        var second=tx.execute(s->service.prepareManual(entry,"NOW",null));
        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(service.status(first.id()).status()).isEqualTo("CANCELLED");
    }

    @Test void cancelledBatchWithPublishedStoryDoesNotRelease(){
        var first=tx.execute(s->service.prepareManual(entry,"NOW",null));
        db.update("UPDATE ig_quiz_story SET status='PUBLISHED' WHERE id=?",first.quizzes().getFirst().stories().getFirst().id());
        tx.execute(s->service.cancel(first.id(),"ANNULLA QUIZ "+first.id()));
        assertThatThrownBy(()->tx.execute(s->service.prepareManual(entry,"NOW",null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("già");
    }

    @Test void explicitDatesConsecutiveAndCustomHoursWithRenderedTemplate() throws Exception {
        var list=List.of(
            new InstagramQuizService.DatedQuizInput("2026-11-27","CANON","Quale dettaglio viene rivelato nel romanzo?","Una risposta verificabile sufficientemente lunga.","Romanzo di esempio, capitolo 12",null,"18:00"),
            new InstagramQuizService.DatedQuizInput("2026-11-28","LEGENDS","Quale altro dettaglio del racconto viene rivelato?","Una seconda risposta verificabile sufficientemente lunga.","Racconto di esempio, capitolo 13","10:00",null)
        );
        var draft=tx.execute(s->service.prepareFixedBatch(list));
        assertThat(draft.quizzes()).extracting(InstagramQuizService.Quiz::day).containsExactly(LocalDate.parse("2026-11-27"),LocalDate.parse("2026-11-28"));
        assertThat(draft.quizzes().getFirst().stories().get(1).publishAt().atZoneSameInstant(InstagramQuizService.ROME).getHour()).isEqualTo(18);
        assertThat(draft.confirmation()).isNotNull();
        var images=service.graphics(draft.id(),1);
        assertThat(images).hasSize(2);
        for(byte[] bytes:images){
            var image=javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            assertThat(image.getWidth()).isEqualTo(1080);
            assertThat(image.getHeight()).isEqualTo(1920);
        }
    }

    @Test void opinionBatchRendersOnlyQuestionsAndSchedulesAfterApproval() throws Exception {
        var entries=List.of(new InstagramQuizService.OpinionInput("Luke Skywalker è stato rovinato nella trilogia sequel?","Diteci la vostra."),
                new InstagramQuizService.OpinionInput("Kylo Ren è un personaggio sottovalutato?",null));
        var draft=tx.execute(s->service.prepareOpinions(LocalDate.parse("2026-11-27"),2,entries,null));
        assertThat(draft.quizzes()).hasSize(2);
        for(var opinion:draft.quizzes()){
            assertThat(opinion.continuity()).isEqualTo("OPINION");
            assertThat(opinion.answer()).isEmpty();
            assertThat(opinion.source()).isEmpty();
            assertThat(opinion.stories()).hasSize(1);
            assertThat(opinion.stories().getFirst().hasImage()).isTrue();
            assertThat(opinion.slotEvidence()).contains("EXPLORATION_INSUFFICIENT_EVIDENCE");
            var bytes=service.graphics(draft.id(),opinion.position());
            assertThat(bytes).hasSize(1);
            var image=javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes.getFirst()));
            assertThat(image.getWidth()).isEqualTo(1080);
            assertThat(image.getHeight()).isEqualTo(1920);
            assertThat(image.getRGB(10,10)&0xFFFFFF).isEqualTo(0);
        }
        assertThat(draft.quizzes().get(1).day()).isAfterOrEqualTo(draft.quizzes().getFirst().day().plusDays(2));
        assertThatThrownBy(()->tx.execute(s->service.schedule(draft.id(),"wrong"))).isInstanceOf(IllegalArgumentException.class);
        var scheduled=tx.execute(s->service.schedule(draft.id(),draft.confirmation()));
        assertThat(scheduled.status()).isEqualTo("SCHEDULED");
    }

    @Test void opinionNowUsesApprovalTimeAndRetainsCalendarProtection(){
        var entries=List.of(new InstagramQuizService.OpinionInput("I Jedi erano responsabili della propria caduta?","Da che parte state?"));
        var draft=tx.execute(s->service.prepareOpinions(LocalDate.parse("2026-11-26"),2,entries,"NOW"));
        when(clock.instant()).thenReturn(start.plusSeconds(60));
        when(calendar.snapshot()).thenReturn(List.of(new YouTubeStoryWindows.Release("release",start)));
        assertThatThrownBy(()->tx.execute(s->service.schedule(draft.id(),draft.confirmation()))).isInstanceOf(IllegalStateException.class).hasMessageContaining("Conflitto");
        when(calendar.snapshot()).thenReturn(List.of());
        var scheduled=tx.execute(s->service.schedule(draft.id(),draft.confirmation()));
        assertThat(scheduled.quizzes().getFirst().stories().getFirst().publishAt().toInstant()).isEqualTo(start.plusSeconds(60));
    }

    @Test void invalidOpinionRollsBackEntireBatch(){
        var entries=List.of(new InstagramQuizService.OpinionInput("Luke Skywalker è stato rovinato nella trilogia sequel?",null),
                new InstagramQuizService.OpinionInput("Kylo Ren è un personaggio sottovalutato?","Etichetta non consentita"));
        assertThatThrownBy(()->tx.execute(s->service.prepareOpinions(LocalDate.parse("2026-11-27"),2,entries,null))).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.listBatches(1)).isEmpty();
    }

    @Test void rejectsInvalidItalianOffsetAndAnswerBeforeQuestion(){
        assertThatThrownBy(()->InstagramQuizService.manualTime("2026-11-27T10:00:00+02:00"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->service.prepareManual(entry,"2026-11-27T11:00:00+01:00","2026-11-27T10:00:00+01:00"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
