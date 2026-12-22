package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.model.HealthReport;
import java.awt.BorderLayout;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;

/** Vue d'ensemble : identité, alimentation, consommation, iLO, santé en un coup d'œil. */
final class OverviewPanel implements DashboardPanel {
    private final ServerContext ctx;
    private final String host;
    private final KeyValuePanel kv = new KeyValuePanel();
    private final JPanel root = new JPanel(new BorderLayout());

    OverviewPanel(ServerContext ctx, String host) {
        this.ctx = ctx;
        this.host = host;
        root.add(new JScrollPane(kv), BorderLayout.CENTER);
        kv.title(I18n.f("Serveur"));
        kv.add(I18n.f("État"), I18n.f("En attente de la première lecture…"));
        kv.done();
    }

    @Override
    public JComponent component() {
        return root;
    }

    @Override
    public void onSnapshot(Snapshot s) {
        Generation g = ctx.generation();
        kv.clear();
        kv.title(I18n.f("Serveur"));
        kv.add(I18n.f("Modèle"), s.model);
        kv.add(I18n.f("Nom"), s.serverName == null || s.serverName.isEmpty() ? ctx.serverName() : s.serverName);
        kv.add(I18n.f("Adresse"), host);
        kv.add(I18n.f("Alimentation"), powerText(s), s.isOn() ? Ui.OK : s.isOff() ? Ui.NEUTRAL : null);
        if (s.uid != null) {
            kv.add("UID", s.uid);
        }
        kv.add(I18n.f("Sous tension (cumul)"), s.powerOnMinutes == null ? null : duration(s.powerOnMinutes));
        kv.add(I18n.f("Consommation"), wattsText(s));
        kv.title(g == Generation.LO100 ? I18n.f("Contrôleur LO100") : "iLO");
        if (g == Generation.LO100) {
            kv.add(I18n.f("Accès"), I18n.f("IPMI 2.0 (UDP 623), lecture seule"));
        } else {
            kv.add(I18n.f("Processeur de gestion"), s.firmware == null || s.firmware.managementProcessor().isEmpty()
                    ? (g == Generation.ILO2 ? "iLO 2" : "iLO 3") : s.firmware.managementProcessor());
            kv.add("Firmware", s.firmware == null ? null : s.firmware.version());
            kv.add(I18n.f("Date du firmware"), s.firmware == null ? null : s.firmware.date());
            kv.add(I18n.f("Licence"), s.firmware == null ? null : s.firmware.licenseType());
        }
        if (s.health != null && !s.health.glance().isEmpty()) {
            kv.title(I18n.f("Santé"));
            for (Map.Entry<String, String> e : s.health.glance().entrySet()) {
                HealthReport.Status st = HealthReport.Status.of(e.getValue());
                kv.add(label(e.getKey()), e.getValue(), st == HealthReport.Status.UNKNOWN ? null : Ui.color(st));
            }
        }
        if (!s.sensors.isEmpty()) {
            long bad = s.sensors.stream().filter(x -> Lo100Texts.isFault(x.status())).count();
            long withValue = s.sensors.stream().filter(Lo100Texts::measured).count();
            kv.title(I18n.f("Capteurs"));
            kv.add(I18n.f("Capteurs lus"), I18n.f("{0} ({1} avec mesure)", s.sensors.size(), withValue));
            kv.add(I18n.f("Hors seuil"), Long.toString(bad), bad == 0 ? Ui.OK : Ui.BAD);
        }
        kv.title(I18n.f("Actualisation"));
        kv.add(I18n.f("Dernière lecture"), DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")
                .format(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(s.timeMillis), java.time.ZoneId.systemDefault())));
        for (String w : s.warnings) {
            kv.add(I18n.f("Avertissement"), w, Ui.WARN);
        }
        kv.done();
    }

    static String powerText(Snapshot s) {
        if (s.power == null) {
            return null;
        }
        return s.isOn() ? I18n.f("Allumé") : s.isOff() ? I18n.f("Éteint") : s.power;
    }

    static String wattsText(Snapshot s) {
        if (s.watts == null) {
            return s.isOn() ? I18n.f("pas de mesure") : null;
        }
        return s.watts + " W" + (s.wattsIsAverage ? " (moyenne)" : "");
    }

    static String duration(long minutes) {
        long d = minutes / (60 * 24);
        long h = minutes / 60 % 24;
        long m = minutes % 60;
        return d > 0 ? d + " j " + h + " h " + m + " min" : h + " h " + m + " min";
    }

    static String label(String key) {
        switch (key) {
            case "FANS": return I18n.f("Ventilateurs");
            case "FANS_REDUNDANCY": return I18n.f("Redondance des ventilateurs");
            case "TEMPERATURE": return I18n.f("Températures");
            case "VRM": return I18n.f("Régulateurs de tension");
            case "POWER_SUPPLIES": return I18n.f("Alimentations");
            case "POWER_SUPPLIES_REDUNDANCY": return I18n.f("Redondance des alimentations");
            case "DRIVE": return I18n.f("Disques");
            case "PROCESSOR": return I18n.f("Processeurs");
            case "MEMORY": return I18n.f("Mémoire");
            case "BIOS_HARDWARE": return I18n.f("Matériel / BIOS");
            case "NETWORK": return I18n.f("Réseau");
            case "STORAGE": return I18n.f("Stockage");
            default:
                String t = key.replace('_', ' ').toLowerCase(Locale.ROOT);
                return Character.toUpperCase(t.charAt(0)) + t.substring(1);
        }
    }
}
