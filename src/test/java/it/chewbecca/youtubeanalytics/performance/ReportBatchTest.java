package it.chewbecca.youtubeanalytics.performance;

import java.io.IOException;
import java.io.StringReader;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;

@JdbcTest
@Import(ExtendedReportingRepository.class)
class ReportBatchTest {
    @Autowired ExtendedReportingRepository repository;
    @Autowired JdbcTemplate db;
    private static final String HEADER = "date,channel_id,video_id,traffic_source_type,traffic_source_detail,device_type,operating_system,video_thumbnail_impressions,video_thumbnail_impressions_ctr\n";
    private static final String ID = "ABCDEFGHIJK";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 14);
    private static final Instant NOW = Instant.parse("2026-12-15T00:00:00Z");
    private static String row(int i) {
        return "20261214,owner," + ID + ",5,topic-" + i + ",3,2,100,0.12\n";
    }

    @Test void boundedBatchesIncludeTailAndFilterBeforeCollecting() throws IOException {
        var sizes = new ArrayList<Integer>();
        var batch = new ReportBatch<ExtendedReportingCsv.ReachRow>(r -> !r.detail().equals("topic-0"),
                rows -> sizes.add(rows.size()));
        var csv = new StringBuilder(HEADER);
        for (int i=0; i<502; i++) csv.append(row(i));
        ExtendedReportingCsv.reach(new StringReader(csv.toString()), "owner", DAY, batch);
        batch.flush();
        assertThat(sizes).containsExactly(250,250,1);
    }

    @Test @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void lateDuplicateOrChannelChangeRollsBackAllPriorBatches() throws IOException {
        var old = new YouTubeReportingClient.Report("old", DAY, NOW, "unused");
        var next = new YouTubeReportingClient.Report("new", DAY, NOW.plusSeconds(5), "unused");
        String type = ExtendedReportingRepository.REACH;
        repository.importCsv("owner",type,old,NOW,new StringReader(HEADER + row(0)),Set.of(ID),()->{});
        var csv = new StringBuilder(HEADER);
        for (int i=1;i<=503;i++) csv.append(row(i));
        try {
            assertThatThrownBy(()->repository.importCsv("owner", type, next, NOW,
                    new StringReader(csv.toString()+row(1)), Set.of(ID), ()->{})).isInstanceOf(IOException.class);
            assertThatThrownBy(()->repository.importCsv("owner", type, next, NOW,
                    new StringReader(csv.toString()), Set.of(ID), ()->{throw new IllegalStateException();}))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(repository.isCurrent("owner",type,next)).isFalse();
            assertThat(db.queryForList("select source_detail from advisor_segmented_reach where channel_id=? and report_day=?",
                    String.class,"owner",DAY)).containsExactly("topic-0");
        } finally {
            db.update("delete from advisor_extended_day where channel_id=? and report_day=?","owner",DAY);
        }
    }
}
