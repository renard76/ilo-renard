package eu.lerenard.ilo.core.kvm.pointer;

import java.util.Locale;

/**
 * Courbe d'accélération de l'hôte distant : pour un événement souris de {@code steps[i]} unités, le pointeur de
 * l'hôte se déplace en moyenne de {@code hostPerEvent[i]} pixels. Les hôtes accélèrent (Windows : « précision du
 * pointeur », Linux : profil adaptatif) et les contrôleurs relaient les événements en relatif, donc un déplacement
 * local de N pixels ne donne pas N pixels à distance. La courbe mesurée sert à {@link MouseCompensator}.
 */
public final class MouseCalibration {
    private static final MouseCalibration IDENTITY = new MouseCalibration(new int[] {1, 127}, new double[] {1, 127});

    private final int[] steps;
    private final double[] hostPerEvent;

    public MouseCalibration(int[] steps, double[] hostPerEvent) {
        if (steps.length < 2 || steps.length != hostPerEvent.length) {
            throw new IllegalArgumentException("au moins deux points et autant de mesures");
        }
        for (int i = 0; i < steps.length; i++) {
            if (steps[i] < 1 || (i > 0 && steps[i] <= steps[i - 1]) || !(hostPerEvent[i] > 0)) {
                throw new IllegalArgumentException("pas croissants et déplacements positifs attendus");
            }
        }
        this.steps = steps.clone();
        this.hostPerEvent = hostPerEvent.clone();
    }

    /** Hôte sans accélération : un pixel pour une unité. */
    public static MouseCalibration identity() {
        return IDENTITY;
    }

    public boolean isIdentity() {
        return this == IDENTITY;
    }

    /**
     * Déplacement moyen du pointeur de l'hôte pour un événement de {@code raw} unités. Le gain (déplacement / unités)
     * est interpolé linéairement entre les points mesurés, constant au-delà.
     */
    public double host(double raw) {
        if (raw <= 0) {
            return 0;
        }
        int last = steps.length - 1;
        if (raw <= steps[0]) {
            return hostPerEvent[0] / steps[0] * raw;
        }
        if (raw >= steps[last]) {
            return hostPerEvent[last] / steps[last] * raw;
        }
        for (int i = 1; i <= last; i++) {
            if (raw <= steps[i]) {
                double g0 = hostPerEvent[i - 1] / steps[i - 1];
                double g1 = hostPerEvent[i] / steps[i];
                double t = (raw - steps[i - 1]) / (double) (steps[i] - steps[i - 1]);
                return raw * (g0 + t * (g1 - g0));
            }
        }
        return hostPerEvent[last] / steps[last] * raw;
    }

    /** Sérialisation texte : {@code v1;1:0.57,2:1.28,...}. */
    public String serialize() {
        StringBuilder b = new StringBuilder("v1;");
        for (int i = 0; i < steps.length; i++) {
            if (i > 0) {
                b.append(',');
            }
            b.append(steps[i]).append(':').append(String.format(Locale.ROOT, "%.3f", hostPerEvent[i]));
        }
        return b.toString();
    }

    /** Relit {@link #serialize()} ; {@code null} si le texte est absent ou invalide. */
    public static MouseCalibration parse(String text) {
        if (text == null || !text.startsWith("v1;")) {
            return null;
        }
        try {
            String[] parts = text.substring(3).split(",");
            int[] s = new int[parts.length];
            double[] h = new double[parts.length];
            for (int i = 0; i < parts.length; i++) {
                String[] kv = parts[i].split(":");
                s[i] = Integer.parseInt(kv[0].trim());
                h[i] = Double.parseDouble(kv[1].trim());
            }
            return new MouseCalibration(s, h);
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    @Override
    public String toString() {
        return serialize();
    }
}
