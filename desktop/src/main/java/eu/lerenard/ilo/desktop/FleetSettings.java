package eu.lerenard.ilo.desktop;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Préférences non sensibles de la vue flotte. */
final class FleetSettings {
    static final int[] INTERVALS = {15, 30, 60, 300, 0};
    int intervalSeconds = 30;
    double temperatureThreshold = 70;
    boolean notifications = true;
    private final Path file;
    FleetSettings(Path file) { this.file = file; load(); }
    private void load() {
        if (!Files.isRegularFile(file)) return;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
            int interval = Integer.parseInt(p.getProperty("intervalSeconds", "30"));
            double threshold = Double.parseDouble(p.getProperty("temperatureThreshold", "70"));
            if (validInterval(interval)) intervalSeconds = interval;
            if (Double.isFinite(threshold) && threshold >= -50 && threshold <= 200) temperatureThreshold = threshold;
            notifications = Boolean.parseBoolean(p.getProperty("notifications", "true"));
        } catch (IOException | RuntimeException ignored) { }
    }
    void save() throws IOException {
        Files.createDirectories(file.getParent());
        Properties p = new Properties(); p.setProperty("intervalSeconds", Integer.toString(intervalSeconds));
        p.setProperty("temperatureThreshold", Double.toString(temperatureThreshold));
        p.setProperty("notifications", Boolean.toString(notifications));
        try (OutputStream out = Files.newOutputStream(file)) { p.store(out, I18n.t("fleet.settings.comment")); }
    }
    static boolean validInterval(int seconds) { for (int v : INTERVALS) if (v == seconds) return true; return false; }
}
