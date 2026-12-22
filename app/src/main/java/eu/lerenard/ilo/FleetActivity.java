package eu.lerenard.ilo;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.model.HealthReport;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.lo100.Lo100Status;
import eu.lerenard.ilo.core.lo100.SensorReading;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Tableau de bord en lecture seule, rafraîchi uniquement tant que l'écran est visible. */
public final class FleetActivity extends Activity {
    private static final long REFRESH_MS = 10_000;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, Boolean> pending = new HashMap<>();
    private final Map<String, Card> cards = new HashMap<>();
    private LinearLayout list;
    private boolean visible;
    private final Runnable refresh = new Runnable() {
        @Override public void run() { if (visible) { refreshAll(); handler.postDelayed(this, REFRESH_MS); } }
    };
    private static final class Card {
        final LinearLayout box;
        final TrendView trend;
        final IloServer profile;
        Card(LinearLayout box, TrendView trend, IloServer profile) { this.box = box; this.trend = trend; this.profile = profile; }
    }
    private static final class Reading {
        String power = "INCONNU", error;
        Double temperature, watts;
        long readAt;
        int alerts;
    }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.monitor_fleet_title);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.addView(SecViews.section(this, getString(R.string.monitor_fleet_title)));
        LinearLayout actions = new LinearLayout(this); actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(SecViews.button(this, getString(R.string.monitor_settings), v -> startActivity(new Intent(this, MonitorSettingsActivity.class))),
                new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(actions);
        ScrollView scroll = new ScrollView(this); list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(SecViews.dp(this, 12), 0, SecViews.dp(this, 12), SecViews.dp(this, 12));
        scroll.addView(list); root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1)); setContentView(root);
    }
    @Override protected void onResume() { super.onResume(); visible = true; refresh.run(); }
    @Override protected void onPause() { visible = false; handler.removeCallbacks(refresh); super.onPause(); }

    private void refreshAll() {
        List<IloServer> servers = IloApp.get().store().all();
        for (IloServer s : servers) ensureCard(s);
        cards.keySet().removeIf(id -> servers.stream().noneMatch(s -> id.equals(s.id)));
        list.removeAllViews();
        if (servers.isEmpty()) list.addView(SecViews.note(this, getString(R.string.monitor_no_servers)));
        for (IloServer s : servers) {
            Card c = cards.get(s.id); if (c != null) list.addView(c.box);
            request(s);
        }
    }
    private void ensureCard(IloServer s) {
        Card old = cards.get(s.id);
        if (old != null && sameProfile(old.profile, s)) return;
        if (old != null) cards.remove(s.id);
        LinearLayout box = SecViews.card(this); box.setOnClickListener(v -> startActivity(new Intent(this, ServerActivity.class).putExtra("server_id", s.id)));
        TrendView trend = new TrendView(this);
        box.addView(SecViews.text(this, s.name, 18, SecViews.TEXT, true));
        box.addView(SecViews.text(this, getString(R.string.monitor_generation, s.generation == null ? getString(R.string.core_generation_unknown) : s.generation.name()), 13, SecViews.TEXT2, false));
        box.addView(SecViews.text(this, getString(R.string.monitor_loading), 14, SecViews.TEXT2, false));
        box.addView(trend); cards.put(s.id, new Card(box, trend, s));
    }
    private static boolean sameProfile(IloServer a, IloServer b) {
        return b != null && a.generation == b.generation && java.util.Objects.equals(a.id, b.id)
                && java.util.Objects.equals(a.name, b.name) && java.util.Objects.equals(a.host, b.host)
                && java.util.Objects.equals(a.user, b.user) && java.util.Objects.equals(a.password, b.password)
                && java.util.Objects.equals(a.pinnedCertSha256, b.pinnedCertSha256);
    }
    private void request(IloServer profile) {
        if (Boolean.TRUE.equals(pending.get(profile.id))) return;
        pending.put(profile.id, true);
        try {
            IloApp.get().executorFor(profile.id).execute(() -> {
                Reading result = read(profile);
                runOnUiThread(() -> {
                    pending.remove(profile.id);
                    IloServer latest = IloApp.get().server(profile.id);
                    if (!sameProfile(profile, latest)) { refreshAll(); return; }
                    Card card = cards.get(profile.id); if (card == null) return;
                    card.trend.add(result.temperature, result.watts);
                    String temp = result.temperature == null ? getString(R.string.monitor_unknown) : getString(R.string.monitor_celsius, result.temperature);
                    String age = getString(R.string.monitor_age_seconds, Math.max(0L, (System.currentTimeMillis() - result.readAt) / 1000));
                    String power = "ON".equals(result.power) ? getString(R.string.monitor_power_on)
                            : "OFF".equals(result.power) ? getString(R.string.monitor_power_off) : getString(R.string.monitor_unknown);
                    String summary = getString(R.string.monitor_summary, power, temp, result.alerts, age);
                    card.box.removeViews(1, card.box.getChildCount() - 1);
                    card.box.addView(SecViews.text(this, getString(R.string.monitor_generation,
                            profile.generation == null ? getString(R.string.core_generation_unknown) : profile.generation.name()), 13, SecViews.TEXT2, false));
                    card.box.addView(SecViews.text(this, summary, 14, result.error == null ? SecViews.TEXT : SecViews.WARN, false));
                    if (result.watts != null) card.box.addView(SecViews.text(this,
                            getString(R.string.monitor_watts, result.watts), 14, SecViews.TEXT2, false));
                    if (result.error != null) card.box.addView(SecViews.note(this, getString(R.string.monitor_error, result.error)));
                    card.box.addView(card.trend);
                });
            });
        } catch (RejectedExecutionException e) { pending.remove(profile.id); }
    }
    private Reading read(IloServer s) {
        Reading out = new Reading();
        try {
            if (s.generation == Generation.LO100) {
                out.power = Lo100Status.powerOn(s) ? "ON" : "OFF";
                for (SensorReading sensor : Lo100Status.readSensors(s)) {
                    if ("Temperature".equalsIgnoreCase(sensor.type()) && sensor.value() != null)
                        out.temperature = out.temperature == null ? sensor.value() : Math.max(out.temperature, sensor.value());
                    if (sensor.value() != null && sensor.unit() != null
                            && sensor.unit().toUpperCase(java.util.Locale.ROOT).startsWith("W"))
                        out.watts = out.watts == null ? sensor.value() : Math.max(out.watts, sensor.value());
                    if (sensor.status() != SensorReading.Status.OK && sensor.status() != SensorReading.Status.UNAVAILABLE) out.alerts++;
                }
            } else {
                try (IloSession session = IloApp.get().openSession(s.id)) {
                    out.power = CoreRibcl.hostPower(session);
                    RibclResult health = session.ribcl("<SERVER_INFO MODE=\"read\"><GET_EMBEDDED_HEALTH/></SERVER_INFO>");
                    HealthReport report = HealthReport.parse(health);
                    out.alerts = countIssues(report);
                    HealthReport.Temperature hottest = report.hottest();
                    if (hottest != null && hottest.current() != null) out.temperature = hottest.current().doubleValue();
                    NodeList all = health.data().getElementsByTagName("*");
                    for (int i = 0; i < all.getLength(); i++) {
                        Double watts = wattValue((Element) all.item(i));
                        if (watts != null) out.watts = out.watts == null ? watts : Math.max(out.watts, watts);
                    }
                }
            }
        } catch (Exception e) { out.error = IloApp.get().describeError(e); out.power = getString(R.string.monitor_unknown); }
        if ("OFF".equalsIgnoreCase(out.power)) { // mesures périmées d'un hôte éteint (iLO 2) : ignorées
            out.temperature = null;
            out.watts = null;
        }
        out.readAt = System.currentTimeMillis();
        return out;
    }
    private static int countIssues(HealthReport report) {
        int count = 0;
        for (HealthReport.Fan fan : report.fans()) if (alertStatus(fan.status())) count++;
        for (HealthReport.Temperature temperature : report.temperatures()) if (alertStatus(temperature.status())) count++;
        count += countIssues(report.powerSupplies());
        count += countIssues(report.vrms());
        count += countIssues(report.processors());
        count += countIssues(report.memory());
        count += countIssues(report.nics());
        count += countIssues(report.storage());
        if (count == 0 && alertStatus(report.overall())) count = 1;
        return count;
    }
    private static int countIssues(List<HealthReport.Component> components) {
        int count = 0;
        for (HealthReport.Component component : components) if (alertStatus(component.status())) count++;
        return count;
    }
    private static boolean alertStatus(HealthReport.Status status) {
        return status == HealthReport.Status.WARNING || status == HealthReport.Status.FAILED;
    }
    private static Double wattValue(Element element) {
        org.w3c.dom.NamedNodeMap attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            org.w3c.dom.Node attribute = attributes.item(i);
            if (!attribute.getNodeName().toUpperCase(java.util.Locale.ROOT).contains("WATT")) continue;
            try { return Double.valueOf(attribute.getNodeValue()); }
            catch (NumberFormatException ignored) { }
        }
        return null;
    }
}
