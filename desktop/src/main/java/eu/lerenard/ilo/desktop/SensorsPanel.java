package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.lo100.SensorReading;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;

/**
 * Capteurs IPMI du LO100, dans l'ordre de l'app Android : alimentation, résumé, puis les capteurs avec mesure
 * (par type), puis ceux sans mesure avec la raison en français.
 */
final class SensorsPanel implements DashboardPanel {
    private final JLabel power = Ui.bold(" ");
    private final JLabel summary = new JLabel(" ");
    private final Section measured = new Section(I18n.f("Mesures"));
    private final Section unmeasured = new Section(I18n.f("Capteurs sans mesure"));
    private final JPanel root = new JPanel(new BorderLayout());

    SensorsPanel() {
        JPanel head = new JPanel(new BorderLayout());
        power.setFont(power.getFont().deriveFont(16f));
        head.add(Ui.padded(power, 6), BorderLayout.NORTH);
        head.add(Ui.padded(summary, 6), BorderLayout.SOUTH);
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.add(measured.box);
        body.add(unmeasured.box);
        root.add(head, BorderLayout.NORTH);
        root.add(new JScrollPane(body), BorderLayout.CENTER);
    }

    @Override
    public JComponent component() {
        return root;
    }

    @Override
    public void onSnapshot(Snapshot s) {
        power.setText(s.power == null ? I18n.f("Alimentation : illisible")
                : I18n.f("Alimentation : {0}", s.isOn() ? I18n.f("allumé") : s.isOff() ? I18n.f("éteint") : s.power));
        power.setForeground(s.isOn() ? Ui.OK : s.isOff() ? Ui.NEUTRAL : Ui.WARN);
        if (s.sensors.isEmpty()) {
            summary.setText(s.warnings.isEmpty() ? I18n.f("Aucun capteur lu.") : s.warnings.get(0));
        } else {
            summary.setText(Lo100Texts.summary(s.sensors));
        }
        measured.fill(Lo100Texts.sorted(s.sensors, true));
        unmeasured.fill(Lo100Texts.sorted(s.sensors, false));
    }

    /** Une section (titre + tableau à hauteur de son contenu), masquée si vide. */
    private static final class Section {
        final DefaultTableModel model = Ui.readOnlyModel(I18n.f("Type"), I18n.f("Capteur"), I18n.f("Valeur"), I18n.f("État"), I18n.f("Détails"));
        final List<Color> colors = new ArrayList<>();
        final JTable table = new JTable(model);
        final JPanel box = new JPanel(new BorderLayout());
        final String title;

        Section(String title) {
            this.title = title;
            table.getColumnModel().getColumn(3).setCellRenderer(new Ui.StatusRenderer(
                    row -> row < colors.size() ? colors.get(row) : null));
            table.getColumnModel().getColumn(4).setPreferredWidth(380);
            box.setBorder(BorderFactory.createTitledBorder(title));
            box.add(table.getTableHeader(), BorderLayout.NORTH);
            box.add(table, BorderLayout.CENTER);
        }

        void fill(List<SensorReading> rows) {
            model.setRowCount(0);
            colors.clear();
            for (SensorReading r : rows) {
                colors.add(color(r.status()));
                model.addRow(new Object[] {Lo100Texts.typeLabel(r.type()), r.name(), value(r),
                        Lo100Texts.statusLabel(r.status()), Lo100Texts.detail(r)});
            }
            box.setBorder(BorderFactory.createTitledBorder(title + " (" + rows.size() + ")"));
            box.setVisible(!rows.isEmpty());
            box.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                    table.getRowHeight() * (rows.size() + 1) + 60));
        }
    }

    static String value(SensorReading r) {
        if (r.value() == null) {
            return "—";
        }
        return trim(r.value()) + (r.unit().isEmpty() ? "" : " " + r.unit());
    }

    static Color color(SensorReading.Status s) {
        switch (s) {
            case OK:
                return Ui.OK;
            case NON_CRITICAL:
                return Ui.WARN;
            case CRITICAL:
            case NON_RECOVERABLE:
                return Ui.BAD;
            default:
                return null;
        }
    }

    static String label(SensorReading.Status s) {
        return Lo100Texts.statusLabel(s);
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.2f", v);
    }
}
