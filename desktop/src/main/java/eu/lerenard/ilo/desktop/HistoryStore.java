package eu.lerenard.ilo.desktop;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Historique mémoire borné par serveur et par durée. */
public final class HistoryStore {
    public static final class Sample {
        public final long timeMillis;
        public final Double temperatureC;
        public final Integer watts;
        public final Integer minFan;
        public Sample(long timeMillis, Double temperatureC, Integer watts, Integer minFan) {
            this.timeMillis = timeMillis; this.temperatureC = temperatureC; this.watts = watts; this.minFan = minFan;
        }
    }
    private final int maxSamples;
    private final long retentionMillis;
    private final Map<String, Deque<Sample>> data = new LinkedHashMap<>();

    public HistoryStore() { this(24 * 60, 24L * 60 * 60 * 1000); }
    public HistoryStore(int maxSamples, long retentionMillis) {
        if (maxSamples < 1 || retentionMillis < 1) throw new IllegalArgumentException(I18n.t("fleet.exception.history"));
        this.maxSamples = maxSamples; this.retentionMillis = retentionMillis;
    }
    public synchronized void add(String serverId, Sample sample) {
        Deque<Sample> q = data.computeIfAbsent(serverId, k -> new ArrayDeque<>());
        q.addLast(sample);
        while (q.size() > maxSamples) q.removeFirst();
        long cutoff = sample.timeMillis - retentionMillis;
        while (!q.isEmpty() && q.peekFirst().timeMillis < cutoff) q.removeFirst();
    }
    public synchronized List<Sample> samples(String serverId) {
        Deque<Sample> q = data.get(serverId);
        return q == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(q));
    }
    public synchronized void writeCsv(String serverId, Writer out) throws IOException {
        out.write("timestamp;temperature_c;watts;min_fan\n");
        for (Sample s : samples(serverId)) {
            out.write(Long.toString(s.timeMillis)); out.write(';');
            out.write(value(s.temperatureC)); out.write(';'); out.write(value(s.watts)); out.write(';');
            out.write(value(s.minFan)); out.write('\n');
        }
    }
    private static String value(Object v) { return v == null ? "" : v.toString(); }
}
