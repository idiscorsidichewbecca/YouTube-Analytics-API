package it.chewbecca.youtubeanalytics.instagram;

import it.chewbecca.youtubeanalytics.growthhub.StudioPerformance;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;

@Component
@ConditionalOnProperty(name="app.instagram.enabled", havingValue="true")
public class InstagramImageCleanup {
    private final JdbcTemplate db;
    private final Clock clock;
    private final StudioPerformance performance;

    public InstagramImageCleanup(JdbcTemplate db, Clock clock, StudioPerformance performance) {
        this.db=db;
        this.clock=clock;
        this.performance=performance;
    }

    /** Retain publication receipts, statistics, templates and any batch that still has a future slot. */
    @Scheduled(cron="0 25 4 * * *",zone="Europe/Rome")
    @Transactional
    public void clean() {
        var now = OffsetDateTime.now(clock);
        int published = db.update("""
                update ig_quiz_story set image_data=null
                where status='PUBLISHED' and published_at<=? and image_data is not null
                """, now.minusHours(48));
        int drafts = db.update("""
                update ig_quiz_story set image_data=null
                where status='DRAFT' and image_data is not null and quiz_id in (
                    select q.id from ig_quiz q join ig_quiz_batch b on b.id=q.batch_id
                    where b.status='DRAFT' and b.created_at<=?
                    and not exists (
                        select 1 from ig_quiz q2 join ig_quiz_story s on s.quiz_id=q2.id
                        where q2.batch_id=b.id and (s.publish_at>=? or s.status<>'DRAFT')
                    )
                )
                """, now.minusDays(15), now);
        performance.cleaned(published,drafts);
    }
}
