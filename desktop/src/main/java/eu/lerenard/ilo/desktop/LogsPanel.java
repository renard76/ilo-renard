package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.lo100.Event;
import eu.lerenard.ilo.core.lo100.Lo100Status;
import eu.lerenard.ilo.core.model.LogEntry;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;

/** Journaux : IML et journal de l'iLO (iLO 2/3), journal d'événements SEL (LO100), avec filtre de gravité et recherche. */
final class LogsPanel implements DashboardPanel {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    /** Ligne affichée. */
    static final class Row {
        final String when;
        final String severity;
        final LogEntry.Severity level;
        final String source;
        final int count;
        final String text;

        Row(String when, String severity, LogEntry.Severity level, String source, int count, String text) {
            this.when = when;
            this.severity = severity;
            this.level = level;
            this.source = source;
            this.count = count;
            this.text = text;
        }
    }

    private static final String[] SEVERITIES = {I18n.f("Toutes les gravités"), I18n.f("Information"), I18n.f("Réparé"), I18n.f("Avertissement"),
        I18n.f("Dégradé"), I18n.f("Défaillant")};
    private static final LogEntry.Severity[] SEVERITY_VALUES = {null, LogEntry.Severity.INFORMATIONAL,
        LogEntry.Severity.REPAIRED, LogEntry.Severity.CAUTION, LogEntry.Severity.DEGRADED, LogEntry.Severity.FAILED};

    private final ServerContext ctx;
    private final boolean ilo;
    private final JComboBox<String> which = new JComboBox<>(new String[] {I18n.f("Journal IML (serveur)"), I18n.f("Journal de l'iLO")});
    private final JComboBox<String> severity = new JComboBox<>(SEVERITIES);
    private final JTextField search = new JTextField(18);
    private final DefaultTableModel model = Ui.readOnlyModel(I18n.f("Date"), I18n.f("Gravité"), I18n.f("Source"), I18n.f("Nb"), I18n.f("Description"));
    private final JTable table = new JTable(model);
    private final JLabel count = new JLabel(" ");
    private final JPanel root = new JPanel(new BorderLayout());
    private final List<Row> rows = new ArrayList<>();
    private final List<Color> colors = new ArrayList<>();
    private int generation; // ignore les réponses d'un chargement dépassé

    LogsPanel(ServerContext ctx) {
        this.ctx = ctx;
        this.ilo = ctx.generation().isIlo();
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        if (ilo) {
            bar.add(which);
        } else {
            bar.add(new JLabel(I18n.f("Journal d'événements système (SEL)")));
        }
        bar.add(severity);
        bar.add(search);
        JButton refresh = new JButton(I18n.f("Actualiser"));
        refresh.addActionListener(e -> load());
        bar.add(refresh);
        bar.add(count);
        severity.setEnabled(ilo);
        which.addActionListener(e -> load());
        severity.addActionListener(e -> applyFilter());
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applyFilter();
            }
        });
        table.getColumnModel().getColumn(1).setCellRenderer(new Ui.StatusRenderer(
                row -> row < colors.size() ? colors.get(row) : null));
        table.getColumnModel().getColumn(0).setPreferredWidth(120);
        table.getColumnModel().getColumn(1).setPreferredWidth(100);
        table.getColumnModel().getColumn(2).setPreferredWidth(130);
        table.getColumnModel().getColumn(3).setPreferredWidth(40);
        table.getColumnModel().getColumn(4).setPreferredWidth(560);
        root.add(bar, BorderLayout.NORTH);
        root.add(new JScrollPane(table), BorderLayout.CENTER);
    }

    @Override
    public JComponent component() {
        return root;
    }

    @Override
    public void load() {
        final int mine = ++generation;
        count.setText(I18n.f("Chargement…"));
        if (!ilo) {
            ctx.direct(Lo100Status::readEvents, events -> {
                if (mine == generation) {
                    show(fromEvents(events));
                }
            }, e -> failed(mine, e));
            return;
        }
        boolean iml = which.getSelectedIndex() == 0;
        String block = "<" + (iml ? "SERVER_INFO" : "RIB_INFO") + " MODE=\"read\"><GET_EVENT_LOG/></"
                + (iml ? "SERVER_INFO" : "RIB_INFO") + ">";
        ctx.io(s -> LogEntry.parse(s.ribcl(block)), log -> {
            if (mine == generation) {
                show(fromLog(log));
            }
        }, e -> failed(mine, e));
    }

    private void failed(int mine, Throwable e) {
        if (mine == generation) {
            count.setText(I18n.f("Échec du chargement"));
            ctx.fail(e);
        }
    }

    static List<Row> fromLog(LogEntry.Log log) {
        List<Row> out = new ArrayList<>();
        for (LogEntry e : log.newestFirst()) {
            out.add(new Row(e.lastUpdate() == null ? e.lastUpdateText() : WHEN.format(e.lastUpdate()),
                    e.severityText(), e.severity(), e.eventClass(), e.count(), e.description()));
        }
        return out;
    }

    static List<Row> fromEvents(List<Event> events) {
        List<Row> out = new ArrayList<>();
        for (int i = events.size() - 1; i >= 0; i--) {
            Event e = events.get(i);
            out.add(new Row(e.timestamp() == null ? "—" : WHEN.format(e.timestamp()), "—", LogEntry.Severity.UNKNOWN,
                    "SEL #" + e.id(), 1, e.description()));
        }
        return out;
    }

    private void show(List<Row> list) {
        rows.clear();
        rows.addAll(list);
        applyFilter();
    }

    private void applyFilter() {
        LogEntry.Severity want = SEVERITY_VALUES[severity.getSelectedIndex()];
        String q = search.getText().trim().toLowerCase(Locale.ROOT);
        model.setRowCount(0);
        colors.clear();
        for (Row r : rows) {
            if (want != null && r.level != want) {
                continue;
            }
            if (!q.isEmpty() && !r.text.toLowerCase(Locale.ROOT).contains(q) && !r.source.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            colors.add(color(r.level));
            model.addRow(new Object[] {r.when, r.severity, r.source, r.count, r.text});
        }
        count.setText(I18n.f("{0} / {1} événements", model.getRowCount(), rows.size()));
    }

    static Color color(LogEntry.Severity s) {
        switch (s) {
            case FAILED:
            case DEGRADED:
                return Ui.BAD;
            case CAUTION:
                return Ui.WARN;
            case REPAIRED:
                return Ui.OK;
            default:
                return null;
        }
    }
}
