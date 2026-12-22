package eu.lerenard.ilo.desktop;

import java.util.ArrayList;
import java.util.List;

/** Historique borné des mesures de consommation (watts), thread-safe. */
public final class PowerHistory {
    /** Une mesure. */
    public static final class Sample {
        public final long timeMillis;
        public final int watts;

        Sample(long timeMillis, int watts) {
            this.timeMillis = timeMillis;
            this.watts = watts;
        }
    }

    private final int capacity;
    private final List<Sample> samples = new ArrayList<>();

    public PowerHistory(int capacity) {
        this.capacity = capacity;
    }

    public synchronized void add(long timeMillis, int watts) {
        if (samples.size() >= capacity) {
            samples.remove(0);
        }
        samples.add(new Sample(timeMillis, watts));
    }

    public synchronized List<Sample> copy() {
        return new ArrayList<>(samples);
    }

    public synchronized void clear() {
        samples.clear();
    }
}
