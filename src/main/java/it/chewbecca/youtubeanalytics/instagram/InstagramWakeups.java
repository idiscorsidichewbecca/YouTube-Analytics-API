package it.chewbecca.youtubeanalytics.instagram;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Only a wake-up hint. The database remains authoritative for claims and retries. */
@Component
class InstagramWakeups {
    final Queue stories = new Queue();
    final Queue reels = new Queue();

    static final class Queue {
        private Instant checkAt = Instant.MIN;
        private long generation;

        void invalidateAfterCommit() {
            if (!TransactionSynchronizationManager.isSynchronizationActive()) {
                invalidate();
                return;
            }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { invalidate(); }
            });
        }

        private synchronized void invalidate() {
            generation++;
            checkAt = Instant.MIN;
        }

        boolean due(Instant now, Supplier<OffsetDateTime> first) {
            long seen;
            synchronized (this) {
                if (now.isBefore(checkAt)) return false;
                seen = generation;
            }
            // Never hold the monitor while waiting for a connection: afterCommit still owns one.
            var next = first.get();
            synchronized (this) {
                if (generation != seen) return true;
                if (next != null && !next.toInstant().isAfter(now)) return true;
                checkAt = now.plus(Duration.ofMinutes(5));
                if (next != null && next.toInstant().isBefore(checkAt)) checkAt = next.toInstant();
                return false;
            }
        }
    }
}
