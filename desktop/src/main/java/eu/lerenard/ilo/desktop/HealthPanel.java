package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.model.HealthReport;
import java.awt.BorderLayout;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;

/** Santé matérielle (iLO 2 et 3) : ventilateurs, températures, alimentations, processeurs, mémoire, réseau, stockage. */
final class HealthPanel implements DashboardPanel {
    private final DefaultTableModel model = Ui.readOnlyModel(I18n.f("Catégorie"), I18n.f("Élément"), I18n.f("État"), I18n.f("Détails"));
    private final List<Color> colors = new ArrayList<>();
    private final JTable table = new JTable(model);
    private final JLabel info = new JLabel(" ");
    private final JPanel root = new JPanel(new BorderLayout());

    HealthPanel() {
        table.setAutoCreateRowSorter(true);
        table.getColumnModel().getColumn(2).setCellRenderer(new Ui.StatusRenderer(
                row -> row < colors.size() ? colors.get(row) : null));
        table.getColumnModel().getColumn(0).setPreferredWidth(110);
        table.getColumnModel().getColumn(1).setPreferredWidth(200);
        table.getColumnModel().getColumn(2).setPreferredWidth(100);
        table.getColumnModel().getColumn(3).setPreferredWidth(420);
        root.add(Ui.padded(info, 4), BorderLayout.NORTH);
        root.add(new JScrollPane(table), BorderLayout.CENTER);
    }

    @Override
    public JComponent component() {
        return root;
    }

    @Override
    public void onSnapshot(Snapshot s) {
        model.setRowCount(0);
        colors.clear();
        HealthReport h = s.health;
        if (h == null) {
            info.setText(I18n.f("Santé matérielle non disponible (serveur éteint ou non prise en charge)."));
            return;
        }
        info.setText(I18n.f("Dernière lecture réussie à {0}", java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
                .format(java.time.LocalTime.ofInstant(java.time.Instant.ofEpochMilli(s.timeMillis),
                        java.time.ZoneId.systemDefault()))));
        for (HealthReport.Fan f : h.fans()) {
            add(I18n.f("Ventilateur"), f.label(), f.status(), f.statusText(),
                    (f.speed() == null ? "—" : f.speed() + " " + (f.unit().isEmpty() ? "" : f.unit()))
                            + (f.zone().isEmpty() ? "" : " · zone " + f.zone()));
        }
        for (HealthReport.Temperature t : h.temperatures()) {
            add(I18n.f("Température"), t.label(), t.status(), t.statusText(),
                    (t.current() == null ? "—" : t.current() + " " + t.unit())
                            + (t.caution() == null ? "" : " · alerte " + t.caution())
                            + (t.critical() == null ? "" : " · critique " + t.critical())
                            + (t.location().isEmpty() ? "" : " · " + t.location()));
        }
        components(I18n.f("Alimentation"), h.powerSupplies());
        for (Map.Entry<String, String> e : h.powerSummary().entrySet()) {
            add(I18n.f("Alimentation"), e.getKey(), HealthReport.Status.UNKNOWN, "", e.getValue());
        }
        components("VRM", h.vrms());
        components(I18n.f("Processeur"), h.processors());
        components(I18n.f("Mémoire"), h.memory());
        components(I18n.f("Réseau"), h.nics());
        components(I18n.f("Stockage"), h.storage());
        components(I18n.f("Firmware"), h.firmware());
    }

    private void components(String category, List<HealthReport.Component> list) {
        for (HealthReport.Component c : list) {
            StringBuilder d = new StringBuilder();
            for (Map.Entry<String, String> p : c.properties().entrySet()) {
                if (p.getKey().equals("STATUS") || p.getKey().equals("LABEL") || p.getValue().isEmpty()) {
                    continue;
                }
                if (d.length() > 0) {
                    d.append(" · ");
                }
                d.append(p.getKey().toLowerCase(java.util.Locale.ROOT).replace('_', ' ')).append(": ").append(p.getValue());
            }
            add(category, c.label(), c.status(), c.statusText(), d.toString());
        }
    }

    private void add(String category, String item, HealthReport.Status st, String statusText, String details) {
        colors.add(st == HealthReport.Status.UNKNOWN ? null : Ui.color(st));
        model.addRow(new Object[] {category, item, statusText.isEmpty() ? Ui.label(st) : statusText, details});
    }
}
