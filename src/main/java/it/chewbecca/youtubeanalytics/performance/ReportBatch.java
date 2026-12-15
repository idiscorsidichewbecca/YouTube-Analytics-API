package it.chewbecca.youtubeanalytics.performance;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Synchronous: the next CSV row is read only after the current JDBC batch finishes. */
final class ReportBatch<T> implements Consumer<T> {
    static final int SIZE = 250;
    private final Predicate<T> keep;
    private final Consumer<List<T>> writer;
    private final List<T> buffer = new ArrayList<>(SIZE);

    ReportBatch(Predicate<T> keep, Consumer<List<T>> writer) {
        this.keep = keep;
        this.writer = writer;
    }

    public void accept(T row) {
        if (!keep.test(row)) return;
        buffer.add(row);
        if (buffer.size() == SIZE) flush();
    }

    void flush() {
        if (buffer.isEmpty()) return;
        writer.accept(List.copyOf(buffer));
        buffer.clear();
    }
}
