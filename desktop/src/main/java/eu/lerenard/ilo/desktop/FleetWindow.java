package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.lo100.SensorReading;
import eu.lerenard.ilo.core.model.HealthReport;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GraphicsEnvironment;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/** Vue multi-serveurs : lectures de surveillance en série par serveur, jamais de commande d'écriture. */
final class FleetWindow extends JFrame {
    private static final long serialVersionUID = 1L;
    private static final Color GREEN = new Color(40, 145, 75), RED = new Color(190, 55, 45), GRAY = new Color(120, 125, 130);
    private static final class Row {
        final ServerProfile profile;
        final JPanel panel = new JPanel(new BorderLayout(8, 3));
        final JLabel lamp = new JLabel("●");
        final JLabel details = new JLabel(I18n.t("fleet.waiting"));
        final ScheduledExecutorService worker;
        Snapshot snapshot;
        String error;
        long readAt;
        int failures;
        String askedPassword;
        boolean promptCancelled;
        ScheduledFuture<?> job;
        Row(ServerProfile p) {
            profile = p; worker = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "fleet-" + p.host); t.setDaemon(true); return t;
            });
            lamp.setForeground(GRAY);
            panel.setOpaque(true);
            panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 82));
            panel.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(UIManager.getColor("Component.borderColor")),
                    BorderFactory.createEmptyBorder(7, 9, 7, 9)));
            JPanel left = new JPanel(new BorderLayout(7, 0)); left.add(lamp, BorderLayout.WEST);
            left.add(new JLabel("<html><b>" + html(p.toString()) + "</b> — " + html(p.host) + " · " + MainWindow.generationLabel(p) + "</html>"), BorderLayout.CENTER);
            panel.add(left, BorderLayout.NORTH); panel.add(details, BorderLayout.CENTER);
        }
    }

    private final ProfileStore store;
    private final FleetSettings settings;
    private final HistoryStore history = new HistoryStore(6000, 24L * 60 * 60 * 1000);
    private final SnapshotSource injectedSource;
    private final AlertRules rules = new AlertRules(3);
    private final Map<String, Row> rows = new HashMap<>();
    private final JPanel cards = new JPanel();
    private final DefaultEventModel eventModel = new DefaultEventModel();
    private final JList<String> events = new JList<>(eventModel);
    private final JLabel banner = new JLabel(" ");
    private final TrendChart chart = new TrendChart();
    private final JComboBox<String> interval = new JComboBox<>(new String[] {I18n.t("fleet.interval.15s"), I18n.t("fleet.interval.30s"), I18n.t("fleet.interval.1m"), I18n.t("fleet.interval.5m"), I18n.t("fleet.interval.manual")});
    private TrayIcon tray;
    private double threshold;
    private String selectedId;

    FleetWindow(ProfileStore store) { this(store, null); }

    FleetWindow(ProfileStore store, SnapshotSource source) {
        super(I18n.t("fleet.title")); this.store = store; this.injectedSource = source;
        settings = new FleetSettings(ConfigDirs.defaultDir().resolve("fleet.properties"));
        threshold = settings.temperatureThreshold;
        Ui.decorate(this);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        cards.setLayout(new javax.swing.BoxLayout(cards, javax.swing.BoxLayout.Y_AXIS));
        JPanel left = new JPanel(new BorderLayout(5, 5)); left.add(new JScrollPane(cards), BorderLayout.CENTER);
        JPanel tools = new JPanel(new BorderLayout(0, 2));
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 9, 3));
        JPanel exports = new JPanel(new FlowLayout(FlowLayout.LEFT, 9, 3));
        tools.add(actions, BorderLayout.NORTH);
        tools.add(exports, BorderLayout.SOUTH);
        for (int i=0;i<FleetSettings.INTERVALS.length;i++) if (FleetSettings.INTERVALS[i] == settings.intervalSeconds) interval.setSelectedIndex(i);
        interval.addActionListener(e -> { settings.intervalSeconds = FleetSettings.INTERVALS[interval.getSelectedIndex()]; saveSettings(); scheduleAll(); });
        actions.add(new JLabel(I18n.t("fleet.refresh_interval"))); actions.add(interval);
        JButton refresh = new JButton(I18n.t("fleet.refresh")); Ui.flatButton(refresh); refresh.addActionListener(e -> refreshAll()); actions.add(refresh);
        JButton temp = new JButton(I18n.t("fleet.threshold")); Ui.flatButton(temp); temp.addActionListener(e -> changeThreshold()); actions.add(temp);
        JButton notify = new JButton(I18n.t("fleet.notifications", I18n.t(settings.notifications ? "fleet.yes" : "fleet.no")));
        Ui.flatButton(notify);
        notify.addActionListener(e -> { settings.notifications = !settings.notifications; notify.setText(I18n.t("fleet.notifications", I18n.t(settings.notifications ? "fleet.yes" : "fleet.no"))); saveSettings(); }); actions.add(notify);
        JButton exportEvents = new JButton(I18n.t("fleet.export_events")); Ui.flatButton(exportEvents); exportEvents.addActionListener(e -> exportEvents()); exports.add(exportEvents);
        JButton exportHistory = new JButton(I18n.t("fleet.export_history")); Ui.flatButton(exportHistory); exportHistory.addActionListener(e -> exportHistory()); exports.add(exportHistory);
        left.add(tools, BorderLayout.NORTH);
        JPanel right = new JPanel(new BorderLayout(5,5)); right.add(new JLabel(I18n.t("fleet.history")), BorderLayout.NORTH); right.add(chart, BorderLayout.CENTER);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right); split.setResizeWeight(.62);
        JPanel bottom = new JPanel(new BorderLayout(4,4)); bottom.add(banner, BorderLayout.NORTH); bottom.add(new JScrollPane(events), BorderLayout.CENTER); bottom.setPreferredSize(new Dimension(700,150));
        add(split, BorderLayout.CENTER); add(bottom, BorderLayout.SOUTH);
        setSize(1240, 700); setLocationRelativeTo(null);
        SwingUtilities.invokeLater(() -> split.setDividerLocation(.62));
        loadRows(); installTray();
        addWindowListener(new java.awt.event.WindowAdapter() { @Override public void windowClosed(java.awt.event.WindowEvent e) { closeWorkers(); } });
    }

    private void loadRows() {
        for (ServerProfile p : store.list()) {
            Row row = new Row(p); rows.put(p.id, row); cards.add(row.panel);
            if (selectedId == null) selectedId = p.id;
            MouseAdapter select = new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2) ServerWindow.open(FleetWindow.this, p, store);
                    else { selectedId = p.id; chart.setSamples(history.samples(p.id)); }
                }
            };
            for (java.awt.Component child : row.panel.getComponents()) child.addMouseListener(select);
            row.panel.addMouseListener(select);
            row.details.addMouseListener(select);
            if (p.generation == null) { row.error = I18n.t("fleet.generation_unknown"); render(row); continue; }
            String password = SessionSecrets.get(p.id);
            if (password == null) {
                password = PasswordPrompt.ask(this, p.toString(), p.user, null);
                if (password == null) { row.promptCancelled = true; row.error = I18n.t("fleet.password_missing"); render(row); continue; }
                SessionSecrets.put(p.id, password);
            }
            row.askedPassword = password;
            schedule(row);
        }
        cards.revalidate();
    }
    private void scheduleAll() { for (Row row : rows.values()) schedule(row); }
    private void schedule(Row row) {
        if (row.job != null) row.job.cancel(false);
        if (settings.intervalSeconds == 0 || row.promptCancelled || row.askedPassword == null) return;
        row.job = row.worker.scheduleWithFixedDelay(() -> read(row), 0, settings.intervalSeconds, TimeUnit.SECONDS);
    }
    private void refreshAll() { for (Row row : rows.values()) if (!row.promptCancelled && row.askedPassword != null) row.worker.execute(() -> read(row)); }
    private void read(Row row) {
        try {
            IloServer server = row.profile.toServer(row.askedPassword);
            SnapshotSource source = injectedSource == null
                    ? SnapshotSource.forGeneration(server.generation, SessionFactory.DEFAULT) : injectedSource;
            if (source == null) throw new IOException(I18n.t("fleet.generation_unsupported"));
            Snapshot snap = source.read(server, row.snapshot);
            row.snapshot = snap; row.error = null; row.failures = 0; row.readAt = System.currentTimeMillis();
            Double temperature = snap.isOff() ? null : temperature(snap); // l'iLO 2 garde les dernières mesures hôte éteint
            Integer fan = snap.isOff() ? null : minimumFan(snap);
            history.add(row.profile.id, new HistoryStore.Sample(snap.timeMillis, temperature, snap.isOff() ? null : snap.watts, fan));
            String health = health(snap);
            List<AlertRules.Event> raised = rules.observe(row.profile.id,
                    new AlertRules.Observation(snap.power, health, temperature, true), threshold, Instant.ofEpochMilli(snap.timeMillis));
            SwingUtilities.invokeLater(() -> { render(row); if (row.profile.id.equals(selectedId)) chart.setSamples(history.samples(row.profile.id)); for (AlertRules.Event a : raised) event(a); });
        } catch (Exception failure) {
            row.error = Errors.describe(failure); row.failures++;
            List<AlertRules.Event> raised = rules.observe(row.profile.id,
                    new AlertRules.Observation(null, null, null, false), threshold, Instant.now());
            SwingUtilities.invokeLater(() -> { render(row); for (AlertRules.Event a : raised) event(a); });
        }
    }
    private void render(Row row) {
        Snapshot s = row.snapshot;
        row.lamp.setForeground(s == null ? (row.error == null ? GRAY : RED) : s.isOn() ? GREEN : s.isOff() ? GRAY : new Color(210,145,35));
        String state = s == null || s.power == null ? I18n.t("fleet.power_unknown") : I18n.t("fleet.power", s.power);
        String age = row.readAt == 0 ? I18n.t("fleet.never") : ((System.currentTimeMillis()-row.readAt)/1000) + " s";
        row.details.setText("<html>" + state + I18n.t("fleet.max_temp", s == null || s.isOff() || temperature(s) == null ? "—" : String.format(java.util.Locale.ROOT,"%.1f °C",temperature(s)))
                + I18n.t("fleet.health_alerts", s == null ? "—" : alertCount(s)) + I18n.t("fleet.watts", s == null || s.isOff() || s.watts == null ? "—" : s.watts + " W")
                + I18n.t("fleet.last_read", age) + (row.error == null ? "" : " · <font color='#b00020'>" + html(row.error) + "</font>") + "</html>");
        row.panel.repaint();
    }
    private void event(AlertRules.Event event) {
        String text = event.time + " · " + name(event.serverId) + " · " + event.message;
        eventModel.addElement(text); banner.setText(I18n.t("fleet.alert", event.message));
        if (settings.notifications && tray != null) tray.displayMessage("iLO Renard — " + name(event.serverId), event.message, TrayIcon.MessageType.WARNING);
    }
    private void changeThreshold() {
        String value = JOptionPane.showInputDialog(this, I18n.t("fleet.temperature_threshold"), Double.toString(threshold));
        if (value == null) return;
        try { double v = Double.parseDouble(value); if (!Double.isFinite(v) || v < -50 || v > 200) throw new NumberFormatException(); threshold = settings.temperatureThreshold = v; saveSettings(); }
        catch (NumberFormatException e) { JOptionPane.showMessageDialog(this, I18n.t("fleet.invalid_threshold"), I18n.t("fleet.surveillance"), JOptionPane.ERROR_MESSAGE); }
    }
    private void saveSettings() { try { settings.save(); } catch (IOException e) { banner.setText(I18n.t("fleet.save_error", e.getMessage())); } }
    private void exportEvents() {
        JFileChooser chooser = new JFileChooser(); if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try { StringBuilder b = new StringBuilder(I18n.t("fleet.event_header") + "\n"); for (int i=0;i<eventModel.getSize();i++) b.append(csv(eventModel.getElementAt(i))).append('\n'); Files.writeString(chooser.getSelectedFile().toPath(), b, StandardCharsets.UTF_8); }
        catch (IOException e) { banner.setText(I18n.t("fleet.export_error", e.getMessage())); }
    }
    private void exportHistory() {
        Row r = selectedRow(); if (r == null) { banner.setText(I18n.t("fleet.select_export")); return; }
        JFileChooser chooser = new JFileChooser(); if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try (java.io.Writer out = Files.newBufferedWriter(chooser.getSelectedFile().toPath(), StandardCharsets.UTF_8)) { history.writeCsv(r.profile.id, out); }
        catch (IOException e) { banner.setText(I18n.t("fleet.export_error", e.getMessage())); }
    }
    private void installTray() {
        if (GraphicsEnvironment.isHeadless() || !SystemTray.isSupported()) return;
        try {
            java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g = image.createGraphics(); g.setColor(GREEN); g.fillOval(1, 1, 14, 14); g.dispose();
            tray = new TrayIcon(image, "iLO Renard"); SystemTray.getSystemTray().add(tray);
        }
        catch (Exception ignored) { tray = null; }
    }
    private void closeWorkers() { for (Row r : rows.values()) { if (r.job != null) r.job.cancel(true); r.worker.shutdownNow(); } if (tray != null) SystemTray.getSystemTray().remove(tray); }
    private String name(String id) { Row r = rows.get(id); return r == null ? id : r.profile.toString(); }
    private static Double temperature(Snapshot s) {
        Double max = null;
        if (s.health != null) for (HealthReport.Temperature t : s.health.temperatures()) if (t.current() != null) max = max == null ? t.current().doubleValue() : Math.max(max,t.current());
        for (SensorReading r : s.sensors) if (r.value() != null && "°C".equalsIgnoreCase(r.unit())) max = max == null ? r.value() : Math.max(max,r.value());
        return max;
    }
    private static Integer minimumFan(Snapshot s) {
        Integer min = null;
        if (s.health != null) for (HealthReport.Fan f : s.health.fans()) if (f.speed() != null) min = min == null ? f.speed() : Math.min(min,f.speed());
        for (SensorReading r : s.sensors) if (r.value() != null && r.type() != null && r.type().toLowerCase().contains("fan")) { int v=(int)Math.round(r.value()); min=min==null?v:Math.min(min,v); }
        return min;
    }
    private static String health(Snapshot s) {
        if (s.health != null) return s.health.overall().name();
        for (SensorReading r : s.sensors) if (r.status() != SensorReading.Status.OK && r.status() != SensorReading.Status.UNAVAILABLE) return "WARNING";
        return s.sensors.isEmpty() ? null : "OK";
    }
    private static int alertCount(Snapshot s) {
        int count = 0;
        if (s.health != null) {
            if (s.health.overall() == HealthReport.Status.WARNING || s.health.overall() == HealthReport.Status.FAILED) count++;
            for (HealthReport.Fan f : s.health.fans()) if (f.status() == HealthReport.Status.WARNING || f.status() == HealthReport.Status.FAILED) count++;
            for (HealthReport.Temperature t : s.health.temperatures()) if (t.status() == HealthReport.Status.WARNING || t.status() == HealthReport.Status.FAILED) count++;
        }
        return count;
    }
    private Row selectedRow() { return selectedId == null ? null : rows.get(selectedId); }
    private static String html(String s) { return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;"); }
    private static String csv(String s) { return "\"" + s.replace("\"","\"\"") + "\""; }
    private static final class DefaultEventModel extends javax.swing.DefaultListModel<String> { private static final long serialVersionUID=1L; }
}
