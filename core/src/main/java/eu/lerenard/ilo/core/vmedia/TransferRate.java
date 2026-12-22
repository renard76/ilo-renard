package eu.lerenard.ilo.core.vmedia;

import java.util.ArrayDeque;
import java.util.Locale;

/** Débit moyen des octets lus par le BMC, sur une fenêtre glissante (8 s par défaut). Thread-safe. */
public final class TransferRate {
    private static final class Sample {
        final long timeMs;
        final long bytes;

        Sample(long timeMs, long bytes) {
            this.timeMs = timeMs;
            this.bytes = bytes;
        }
    }

    private final long windowMs;
    private final ArrayDeque<Sample> samples = new ArrayDeque<>();

    public TransferRate() {
        this(8_000);
    }

    public TransferRate(long windowMs) {
        this.windowMs = windowMs;
    }

    /** Enregistre le total d'octets lus à cet instant (horloge monotone en ms). */
    public synchronized void add(long nowMs, long totalBytes) {
        samples.addLast(new Sample(nowMs, totalBytes));
        while (samples.size() > 2 && nowMs - samples.peekFirst().timeMs > windowMs) {
            samples.removeFirst();
        }
    }

    /** Octets par seconde sur la fenêtre, ou 0 s'il n'y a pas encore deux mesures. */
    public synchronized double bytesPerSecond() {
        if (samples.size() < 2) {
            return 0;
        }
        Sample first = samples.peekFirst();
        Sample last = samples.peekLast();
        long dt = last.timeMs - first.timeMs;
        return dt <= 0 ? 0 : (last.bytes - first.bytes) * 1000.0 / dt;
    }

    /** « 1,2 Mo/s », « 640 Ko/s »… */
    public static String format(double bytesPerSecond) {
        if (bytesPerSecond >= 1_000_000) {
            return String.format(Locale.FRANCE, "%.1f Mo/s", bytesPerSecond / 1_000_000);
        }
        return String.format(Locale.FRANCE, "%.0f Ko/s", bytesPerSecond / 1_000);
    }
}
