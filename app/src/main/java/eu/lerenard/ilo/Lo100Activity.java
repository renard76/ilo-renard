package eu.lerenard.ilo;

import android.app.Activity;
import android.content.Intent;
import android.graphics.PorterDuff;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.lo100.Event;
import eu.lerenard.ilo.core.lo100.Lo100Status;
import eu.lerenard.ilo.core.lo100.Lo100Status.PowerAccess;
import eu.lerenard.ilo.core.lo100.Lo100Status.PowerAction;
import eu.lerenard.ilo.core.lo100.SensorReading;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

/**
 * Écran d'un HP LO100 : état d'alimentation, capteurs, journal et commandes d'alimentation
 * verrouillées par défaut. Les échanges IPMI ont lieu hors du thread UI.
 */
public class Lo100Activity extends Activity {
    private static final long AUTO_REFRESH_MS = 30_000L;
    private static final int MAX_EVENTS_SHOWN = 200;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT);

    /** Résultat d'une lecture complète ; chaque partie a son propre message d'erreur. */
    private static final class Snapshot {
        Boolean powerOn;
        List<SensorReading> sensors;
        List<Event> events;
        String powerError;
        String sensorsError;
        String eventsError;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoRefresh = this::load;

    private String serverId;
    private IloServer server;
    private boolean visible;
    private boolean loading;
    /** Invalide les lectures et les confirmations précédant {@code onPause}. */
    private volatile int epoch;
    private boolean autoPaused;
    private LocalDateTime lastSuccess;
    private PowerAccess powerAccess = PowerAccess.READ_ONLY;
    private boolean powerBusy;

    private TextView power;
    private ImageView powerDot;
    private RadioGroup powerMode;
    private View powerUp;
    private View softShutdown;
    private View powerDown;
    private TextView powerFeedback;
    private TextView summary;
    private TextView updated;
    private TextView error;
    private View progress;
    private LinearLayout sensorsBox;
    private LinearLayout eventsBox;
    private View refresh;
    private android.widget.EditText eventFilter;
    private TextView eventsCount;
    private List<Event> allEvents;
    private boolean unmeasuredOpen;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        serverId = getIntent().getStringExtra("server_id");
        server = IloApp.get().server(serverId);
        if (server == null || server.generation != Generation.LO100) {
            Toast.makeText(this, R.string.core_err_unknown_server, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        setContentView(R.layout.lo100_activity);
        setTitle(R.string.lo100_title);
        android.app.ActionBar bar = getActionBar();
        if (bar != null) {
            bar.setDisplayHomeAsUpEnabled(true);
        }
        ((TextView) findViewById(R.id.lo100_name)).setText(server.name);
        ((TextView) findViewById(R.id.lo100_subtitle)).setText(getString(R.string.lo100_subtitle, server.host));
        power = findViewById(R.id.lo100_power);
        powerDot = findViewById(R.id.lo100_power_dot);
        powerMode = findViewById(R.id.lo100_power_mode);
        powerMode.setSaveFromParentEnabled(false);
        powerUp = findViewById(R.id.lo100_power_up);
        softShutdown = findViewById(R.id.lo100_soft_shutdown);
        powerDown = findViewById(R.id.lo100_power_down);
        powerFeedback = findViewById(R.id.lo100_power_feedback);
        powerMode.setOnCheckedChangeListener((group, selected) -> {
            powerAccess = selected == R.id.lo100_power_on_only ? PowerAccess.POWER_ON_ONLY
                    : selected == R.id.lo100_power_control ? PowerAccess.POWER_CONTROL : PowerAccess.READ_ONLY;
            updatePowerControls();
        });
        powerUp.setOnClickListener(v -> confirmPower(PowerAction.POWER_UP, R.string.lo100_power_up));
        softShutdown.setOnClickListener(v -> confirmPower(PowerAction.SOFT_SHUTDOWN, R.string.lo100_confirm_soft_shutdown));
        powerDown.setOnClickListener(v -> confirmPower(PowerAction.POWER_DOWN, R.string.lo100_confirm_power_down));
        updatePowerControls();
        summary = findViewById(R.id.lo100_summary);
        updated = findViewById(R.id.lo100_updated);
        error = findViewById(R.id.lo100_error);
        progress = findViewById(R.id.lo100_progress);
        sensorsBox = findViewById(R.id.lo100_sensors);
        eventsBox = findViewById(R.id.lo100_events);
        refresh = findViewById(R.id.lo100_refresh);
        refresh.setOnClickListener(v -> load());
        findViewById(R.id.lo100_console).setOnClickListener(v -> open(ConsoleActivity.class));
        findViewById(R.id.lo100_media).setOnClickListener(v -> open(VirtualMediaActivity.class));
        eventFilter = findViewById(R.id.lo100_event_filter);
        eventsCount = findViewById(R.id.lo100_events_count);
        eventFilter.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                renderEvents();
            }
        });
        showPower(null);
        power.setText(R.string.lo100_power_unknown);
        updated.setText(R.string.lo100_never);
    }

    private void open(Class<? extends Activity> activity) {
        startActivity(new Intent(this, activity).putExtra(SecBaseActivity.EXTRA_SERVER_ID, serverId));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (power == null) {
            return;
        }
        visible = true;
        load();
    }

    @Override
    protected void onPause() {
        if (power == null) {
            super.onPause();
            return;
        }
        visible = false;
        epoch++;
        powerMode.check(R.id.lo100_power_read_only);
        powerFeedback.setVisibility(View.GONE);
        loading = false;
        handler.removeCallbacks(autoRefresh);
        setBusy(false);
        super.onPause();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void updatePowerControls() {
        powerUp.setEnabled(!powerBusy && powerAccess.allows(PowerAction.POWER_UP));
        softShutdown.setEnabled(!powerBusy && powerAccess.allows(PowerAction.SOFT_SHUTDOWN));
        powerDown.setEnabled(!powerBusy && powerAccess.allows(PowerAction.POWER_DOWN));
        for (int i = 0; i < powerMode.getChildCount(); i++) {
            powerMode.getChildAt(i).setEnabled(!powerBusy);
        }
    }

    private void confirmPower(PowerAction action, int description) {
        final int myEpoch = epoch;
        ConfirmDialog.show(this, server.name, getString(description), () -> {
            if (epoch == myEpoch && visible && !isFinishing() && !powerBusy && powerAccess.allows(action)) {
                sendPower(action, myEpoch);
            }
        });
    }

    private void sendPower(PowerAction action, int myEpoch) {
        final PowerAccess access = powerAccess;
        powerBusy = true;
        setBusy(loading);
        updatePowerControls();
        powerFeedback.setText(R.string.lo100_power_sending);
        powerFeedback.setVisibility(View.VISIBLE);
        try {
            IloApp.get().executorFor(serverId).execute(() -> {
                String failure = null;
                try {
                    if (epoch == myEpoch) {
                        Lo100Status.controlPower(server, access, action);
                    }
                } catch (IOException e) {
                    failure = IloApp.get().describeError(e);
                }
                final String message = failure;
                runOnUiThread(() -> finishPower(myEpoch, message));
            });
        } catch (RejectedExecutionException e) {
            finishPower(myEpoch, IloApp.get().describeError(e));
        }
    }

    private void finishPower(int myEpoch, String failure) {
        powerBusy = false;
        if (isDestroyed() || isFinishing()) {
            return;
        }
        updatePowerControls();
        setBusy(loading);
        if (visible) {
            if (epoch == myEpoch) {
                if (failure == null) {
                    powerFeedback.setText(R.string.lo100_power_accepted);
                } else {
                    powerFeedback.setText(getString(R.string.lo100_power_failed, failure));
                }
            }
            load();
        }
    }

    // ---- lecture -------------------------------------------------------------------------------------

    private void load() {
        handler.removeCallbacks(autoRefresh);
        if (loading || powerBusy || !visible) {
            return;
        }
        loading = true;
        autoPaused = false;
        final int myEpoch = epoch;
        setBusy(true);
        final IloServer target = server;
        try {
            IloApp.get().executorFor(serverId).execute(() -> {
                Snapshot snap = read(target);
                runOnUiThread(() -> {
                    if (epoch != myEpoch || isDestroyed()) {
                        return;
                    }
                    loading = false;
                    setBusy(false);
                    show(snap);
                    scheduleNext(snap);
                });
            });
        } catch (RejectedExecutionException e) {
            loading = false;
            setBusy(false);
        }
    }

    /**
     * Trois lectures indépendantes. Si la première échoue (hôte muet, identifiants refusés), les suivantes ne
     * sont pas tentées : on ne multiplie pas les essais d'authentification sur un BMC.
     */
    private Snapshot read(IloServer s) {
        Snapshot snap = new Snapshot();
        try {
            snap.powerOn = Lo100Status.powerOn(s);
        } catch (Exception e) {
            snap.powerError = IloApp.get().describeError(e);
            return snap;
        }
        try {
            snap.sensors = Lo100Status.readSensors(s);
        } catch (Exception e) {
            snap.sensorsError = IloApp.get().describeError(e);
        }
        try {
            snap.events = Lo100Status.readEvents(s);
        } catch (Exception e) {
            snap.eventsError = IloApp.get().describeError(e);
        }
        return snap;
    }

    private void scheduleNext(Snapshot snap) {
        boolean failed = snap.powerError != null || snap.sensorsError != null || snap.eventsError != null;
        if (failed) {
            autoPaused = true;
            renderUpdated();
            return;
        }
        handler.postDelayed(autoRefresh, AUTO_REFRESH_MS);
    }

    // ---- affichage -----------------------------------------------------------------------------------

    private void setBusy(boolean busy) {
        progress.setVisibility(busy || powerBusy ? View.VISIBLE : View.INVISIBLE);
        refresh.setEnabled(!busy && !powerBusy);
    }

    private void show(Snapshot snap) {
        StringBuilder errors = new StringBuilder();
        if (snap.powerError != null) {
            errors.append(getString(R.string.lo100_error, snap.powerError));
            showPower(null);
        } else {
            lastSuccess = LocalDateTime.now();
            showPower(snap.powerOn);
        }
        if (snap.sensorsError != null) {
            appendLine(errors, getString(R.string.lo100_error_sensors, snap.sensorsError));
        } else if (snap.sensors != null) {
            showSensors(snap.sensors);
        }
        if (snap.eventsError != null) {
            appendLine(errors, getString(R.string.lo100_error_events, snap.eventsError));
        } else if (snap.events != null) {
            showEvents(snap.events);
        }
        if (errors.length() > 0) {
            appendLine(errors, getString(R.string.lo100_auto_paused));
            error.setText(errors);
            error.setVisibility(View.VISIBLE);
        } else {
            error.setVisibility(View.GONE);
        }
        renderUpdated();
    }

    private static void appendLine(StringBuilder sb, String line) {
        if (sb.length() > 0) {
            sb.append('\n');
        }
        sb.append(line);
    }

    private void renderUpdated() {
        if (lastSuccess == null) {
            updated.setText(R.string.lo100_never);
        } else {
            updated.setText(getString(autoPaused ? R.string.lo100_updated_paused : R.string.lo100_updated,
                    lastSuccess.format(CLOCK)));
        }
    }

    private void showPower(Boolean on) {
        int colorRes;
        int text;
        if (on == null) {
            colorRes = R.color.core_power_checking;
            text = R.string.lo100_power_error;
        } else if (on) {
            colorRes = R.color.core_power_on;
            text = R.string.lo100_power_on;
        } else {
            colorRes = R.color.core_power_off;
            text = R.string.lo100_power_off;
        }
        int rgb = getColor(colorRes);
        powerDot.setColorFilter(rgb, PorterDuff.Mode.SRC_IN);
        power.setTextColor(rgb);
        power.setText(text);
    }

    private void showSensors(List<SensorReading> sensors) {
        sensorsBox.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        if (sensors.isEmpty()) {
            addNote(sensorsBox, getString(R.string.lo100_no_sensors));
            summary.setVisibility(View.GONE);
            return;
        }
        Map<String, List<SensorReading>> groups = new LinkedHashMap<>();
        Map<String, List<SensorReading>> unmeasured = new LinkedHashMap<>();
        int faults = 0;
        int unmeasuredCount = 0;
        for (SensorReading r : sensors) {
            if (r.status() == SensorReading.Status.NON_CRITICAL || r.status() == SensorReading.Status.CRITICAL
                    || r.status() == SensorReading.Status.NON_RECOVERABLE) {
                faults++;
            }
            if (r.value() == null && (r.problem() != null || r.states().isEmpty())) {
                unmeasured.computeIfAbsent(reason(r.problem()), k -> new ArrayList<>()).add(r);
                unmeasuredCount++;
            } else {
                groups.computeIfAbsent(r.type(), k -> new ArrayList<>()).add(r);
            }
        }
        summary.setText(faults == 0 ? getString(R.string.lo100_summary_ok)
                : getString(R.string.lo100_summary_faults, faults));
        summary.setTextColor(getColor(faults == 0 ? R.color.core_text_secondary : R.color.core_warning));
        summary.setVisibility(View.VISIBLE);
        List<String> order = new ArrayList<>(groups.keySet());
        order.sort((a, b) -> Integer.compare(typeRank(a), typeRank(b)));
        for (String type : order) {
            TextView heading = (TextView) inflater.inflate(R.layout.core_section_heading, sensorsBox, false);
            heading.setText(typeLabel(type));
            sensorsBox.addView(heading);
            for (SensorReading r : groups.get(type)) {
                sensorsBox.addView(sensorRow(inflater, r));
            }
        }
        if (unmeasuredCount > 0) {
            addUnmeasured(unmeasured, unmeasuredCount);
        }
    }

    /** Températures, ventilateurs et tensions d'abord ; les autres types gardent leur ordre de lecture. */
    private static int typeRank(String type) {
        switch (type) {
            case "Temperature":
                return 0;
            case "Fan":
                return 1;
            case "Voltage":
                return 2;
            case "Current":
                return 3;
            default:
                return 4;
        }
    }

    /** Section repliable en bas : capteurs sans mesure, regroupés par motif traduit. */
    private void addUnmeasured(Map<String, List<SensorReading>> byReason, int count) {
        final TextView toggle = new TextView(this);
        final LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        toggle.setTextColor(getColor(R.color.core_accent));
        toggle.setTextSize(15);
        toggle.setTypeface(toggle.getTypeface(), android.graphics.Typeface.BOLD);
        toggle.setPadding(CoreUi.dp(this, 14), CoreUi.dp(this, 16), CoreUi.dp(this, 14), CoreUi.dp(this, 10));
        toggle.setClickable(true);
        toggle.setFocusable(true);
        final String title = getString(R.string.lo100_unmeasured_heading, count);
        Runnable render = () -> {
            toggle.setText((unmeasuredOpen ? "▾ " : "▸ ") + title);
            toggle.setContentDescription(title);
            body.setVisibility(unmeasuredOpen ? View.VISIBLE : View.GONE);
        };
        toggle.setOnClickListener(v -> {
            unmeasuredOpen = !unmeasuredOpen;
            render.run();
        });
        for (Map.Entry<String, List<SensorReading>> g : byReason.entrySet()) {
            TextView head = new TextView(this);
            head.setText(getString(R.string.lo100_unmeasured_group, g.getKey(), g.getValue().size()));
            head.setTextColor(getColor(R.color.core_text));
            head.setTextSize(14);
            head.setTypeface(head.getTypeface(), android.graphics.Typeface.BOLD);
            head.setPadding(CoreUi.dp(this, 14), CoreUi.dp(this, 6), CoreUi.dp(this, 14), 0);
            body.addView(head);
            StringBuilder names = new StringBuilder();
            for (SensorReading r : g.getValue()) {
                if (names.length() > 0) {
                    names.append(", ");
                }
                names.append(r.name());
            }
            TextView list = new TextView(this);
            list.setText(names);
            list.setTextColor(getColor(R.color.core_text_secondary));
            list.setTextSize(13);
            list.setPadding(CoreUi.dp(this, 14), 0, CoreUi.dp(this, 14), CoreUi.dp(this, 6));
            body.addView(list);
        }
        render.run();
        sensorsBox.addView(toggle);
        sensorsBox.addView(body);
    }

    /** Map IPMI library availability messages to concise localized descriptions. */
    static int reasonRes(String problem) {
        if (problem == null) {
            return R.string.lo100_reason_none;
        }
        String p = problem.toLowerCase(Locale.ROOT);
        if (p.contains("belongs to system software")) {
            return R.string.lo100_reason_software;
        }
        if (p.contains("not valid yet") || p.contains("re-armed")) {
            return R.string.lo100_reason_not_valid;
        }
        if (p.contains("scanning is disabled")) {
            return R.string.lo100_reason_scan_off;
        }
        if (p.startsWith("no reply") || p.contains("did not answer")) {
            return R.string.lo100_reason_no_reply;
        }
        if (p.contains("not present") || p.contains("not installed")) {
            return R.string.lo100_reason_absent;
        }
        if (p.contains("malformed")) {
            return R.string.lo100_reason_malformed;
        }
        if (p.contains("failed") || p.contains("refused")) {
            return R.string.lo100_reason_refused;
        }
        return R.string.lo100_reason_none;
    }

    private String reason(String problem) {
        return getString(reasonRes(problem));
    }

    private View sensorRow(LayoutInflater inflater, SensorReading r) {
        View v = inflater.inflate(R.layout.lo100_sensor_row, sensorsBox, false);
        int rgb = getColor(statusColor(r.status()));
        ((ImageView) v.findViewById(R.id.lo100_sensor_dot)).setColorFilter(rgb, PorterDuff.Mode.SRC_IN);
        ((TextView) v.findViewById(R.id.lo100_sensor_name)).setText(r.name());
        TextView value = v.findViewById(R.id.lo100_sensor_value);
        value.setTextColor(rgb);
        if (r.value() != null) {
            value.setText(r.unit().isEmpty() ? formatValue(r.value())
                    : getString(R.string.lo100_value_unit, formatValue(r.value()), r.unit()));
        } else {
            value.setText(statusLabel(r.status()));
        }
        // Détail : états discrets ou seuils actifs ; l'état si la valeur est affichée mais anormale
        StringBuilder detail = new StringBuilder();
        if (!r.states().isEmpty()) {
            detail.append(String.join(", ", r.states()));
        }
        if (r.value() != null && r.status() != SensorReading.Status.OK) {
            appendDetail(detail, statusLabel(r.status()));
        }
        TextView d = v.findViewById(R.id.lo100_sensor_detail);
        d.setText(detail);
        d.setVisibility(detail.length() == 0 ? View.GONE : View.VISIBLE);
        int max = gaugeMax(r);
        if (r.value() != null && max > 0) {
            int tint = statusTint(r.status());
            int progress = (int) Math.max(0, Math.min(max, Math.round(r.value())));
            ((LinearLayout) v.findViewById(R.id.lo100_sensor_text)).addView(SecViews.gauge(this, progress, max, tint));
        }
        return v;
    }

    /** Échelle de la jauge : température en °C, ventilateur en RPM ou %, tension sans jauge (pas de plage fixe). */
    private static int gaugeMax(SensorReading r) {
        if (r.percentage()) {
            return 100;
        }
        if ("Temperature".equals(r.type()) && "°C".equals(r.unit())) {
            return 100;
        }
        if ("Fan".equals(r.type()) && "RPM".equals(r.unit())) {
            return 10000;
        }
        return 0;
    }

    private static int statusTint(SensorReading.Status s) {
        switch (s) {
            case OK:
                return SecViews.OK;
            case NON_CRITICAL:
                return SecViews.WARN;
            case CRITICAL:
            case NON_RECOVERABLE:
                return SecViews.BAD;
            default:
                return SecViews.NEUTRAL;
        }
    }

    private static void appendDetail(StringBuilder sb, String s) {
        if (sb.length() > 0) {
            sb.append(" · ");
        }
        sb.append(s);
    }

    private static String formatValue(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e9) {
            return Long.toString((long) v);
        }
        return String.format(Locale.getDefault(), "%.2f", v);
    }

    private int statusColor(SensorReading.Status s) {
        switch (s) {
            case OK:
                return R.color.core_power_on;
            case NON_CRITICAL:
                return R.color.core_caution;
            case CRITICAL:
            case NON_RECOVERABLE:
                return R.color.core_warning;
            default:
                return R.color.core_power_checking;
        }
    }

    private String statusLabel(SensorReading.Status s) {
        switch (s) {
            case OK:
                return getString(R.string.lo100_status_ok);
            case NON_CRITICAL:
                return getString(R.string.lo100_status_non_critical);
            case CRITICAL:
                return getString(R.string.lo100_status_critical);
            case NON_RECOVERABLE:
                return getString(R.string.lo100_status_non_recoverable);
            default:
                return getString(R.string.lo100_status_unavailable);
        }
    }

    private String typeLabel(String type) {
        int res;
        switch (type) {
            case "Temperature":
                res = R.string.lo100_type_temperature;
                break;
            case "Fan":
                res = R.string.lo100_type_fan;
                break;
            case "Voltage":
                res = R.string.lo100_type_voltage;
                break;
            case "Current":
                res = R.string.lo100_type_current;
                break;
            case "PowerSupply":
                res = R.string.lo100_type_power_supply;
                break;
            case "PowerUnit":
                res = R.string.lo100_type_power_unit;
                break;
            case "Processor":
                res = R.string.lo100_type_processor;
                break;
            case "Memory":
                res = R.string.lo100_type_memory;
                break;
            case "DriveBay":
                res = R.string.lo100_type_drive_bay;
                break;
            case "CoolingDevice":
                res = R.string.lo100_type_cooling_device;
                break;
            case "PhysicalSecurity":
                res = R.string.lo100_type_physical_security;
                break;
            case "Battery":
                res = R.string.lo100_type_battery;
                break;
            case "Chassis":
                res = R.string.lo100_type_chassis;
                break;
            default:
                return getString(R.string.lo100_type_other, type);
        }
        return getString(res);
    }

    private static final int SEV_INFO = 0;
    private static final int SEV_WARNING = 1;
    private static final int SEV_CRITICAL = 2;
    private static final int SEV_CLEARED = 3;

    /**
     * Severity is inferred from SEL/IPMI wording: a cleared condition is recovered; failures are critical,
     * while degraded, warning, or predictive conditions are warnings.
     */
    static int severity(String description) {
        String s = description == null ? "" : description.toLowerCase(Locale.ROOT);
        if (s.contains("(retiré)")) {
            return SEV_CLEARED;
        }
        boolean nonCritical = s.contains("non-critical") || s.contains("non critical") || s.contains("noncritical");
        if (s.contains("non-recoverable") || s.contains("non recoverable") || s.contains("fail")
                || s.contains("error") || s.contains("lost") || (s.contains("critical") && !nonCritical)) {
            return SEV_CRITICAL;
        }
        if (nonCritical || s.contains("degrad") || s.contains("warn") || s.contains("predict")
                || s.contains("correctable") || s.contains("not redundant")) {
            return SEV_WARNING;
        }
        return SEV_INFO;
    }

    private void showEvents(List<Event> events) {
        allEvents = events;
        renderEvents();
    }

    private void renderEvents() {
        eventsBox.removeAllViews();
        if (allEvents == null) {
            return;
        }
        if (allEvents.isEmpty()) {
            eventsCount.setVisibility(View.GONE);
            addNote(eventsBox, getString(R.string.lo100_no_events));
            return;
        }
        String needle = eventFilter.getText().toString().trim().toLowerCase(Locale.ROOT);
        LayoutInflater inflater = LayoutInflater.from(this);
        int matched = 0;
        int shown = 0;
        for (int i = allEvents.size() - 1; i >= 0; i--) {
            Event e = allEvents.get(i);
            int sev = severity(e.description());
            String when = e.timestamp() == null ? getString(R.string.lo100_event_undated) : e.timestamp().format(STAMP);
            String sevLabel = severityLabel(sev);
            if (!needle.isEmpty() && !(e.description() + "\n" + when + "\n" + sevLabel + "\n#" + e.id())
                    .toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            matched++;
            if (shown >= MAX_EVENTS_SHOWN) {
                continue;
            }
            shown++;
            View v = inflater.inflate(R.layout.lo100_event_row, eventsBox, false);
            int rgb = getColor(severityColor(sev));
            ((ImageView) v.findViewById(R.id.lo100_event_dot)).setColorFilter(rgb, PorterDuff.Mode.SRC_IN);
            ((TextView) v.findViewById(R.id.lo100_event_time)).setText(
                    getString(R.string.lo100_event_head, e.id(), when));
            TextView label = v.findViewById(R.id.lo100_event_severity);
            label.setText(sevLabel);
            label.setTextColor(rgb);
            ((TextView) v.findViewById(R.id.lo100_event_desc)).setText(e.description());
            eventsBox.addView(v);
        }
        if (!needle.isEmpty()) {
            eventsCount.setText(getString(R.string.lo100_events_count, matched, allEvents.size()));
            eventsCount.setVisibility(View.VISIBLE);
        } else {
            eventsCount.setVisibility(View.GONE);
        }
        if (matched == 0) {
            addNote(eventsBox, getString(R.string.lo100_events_none_match));
        } else if (matched > shown) {
            addNote(eventsBox, getString(R.string.lo100_events_truncated, matched - shown));
        }
    }

    private String severityLabel(int sev) {
        switch (sev) {
            case SEV_CRITICAL:
                return getString(R.string.lo100_sev_critical);
            case SEV_WARNING:
                return getString(R.string.lo100_sev_warning);
            case SEV_CLEARED:
                return getString(R.string.lo100_sev_cleared);
            default:
                return getString(R.string.lo100_sev_info);
        }
    }

    private static int severityColor(int sev) {
        switch (sev) {
            case SEV_CRITICAL:
                return R.color.core_warning;
            case SEV_WARNING:
                return R.color.core_caution;
            case SEV_CLEARED:
                return R.color.core_power_on;
            default:
                return R.color.core_power_checking;
        }
    }

    private void addNote(ViewGroup parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(getColor(R.color.core_text_secondary));
        t.setTextSize(14);
        t.setPadding(CoreUi.dp(this, 14), CoreUi.dp(this, 8), CoreUi.dp(this, 14), CoreUi.dp(this, 8));
        parent.addView(t);
    }
}
