package eu.lerenard.ilo;

import android.widget.LinearLayout;
import android.widget.Toast;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.w3c.dom.Element;

/**
 * Alimentation : état, boutons d'alimentation, régulateur de puissance, démarrage automatique, alerte de
 * puissance. Chaque action d'écriture passe par la confirmation à deux temps.
 */
public class PowerActivity extends PowerDashboardActivity {

    private LinearLayout state;
    private LinearLayout watts;
    private LinearLayout uidControls;
    private LinearLayout saverControls;
    private LinearLayout autoControls;
    private LinearLayout alertControls;
    private String shownUid;
    private boolean shownUidSupported;
    private boolean reloadSaver;
    private boolean reloadAuto;
    private boolean reloadAlert;

    private static final class Data {
        String power = "";
        String saver = "";
        String autoPower = "";
        String efficiency = "";
        DashboardPower.Sample watts;
        String alertType = "";
        String alertThreshold = "";
        String alertDuration = "";
        long powerOnMinutes = -1;
        String uid = "";
        boolean uidSupported;
        boolean pwreg;
        boolean saverSupported;
        boolean autoSupported;
    }

    /** Valeurs d'écriture et relecture de {@code SET_HOST_POWER_SAVER}. */
    private static final String[] SAVER_VALUES = {"1", "2", "3", "4"};
    private static final String[] SAVER_ALIASES = {"OFF", "MIN", "AUTO", "MAX"};

    @Override
    protected int titleRes() {
        return R.string.sec_power;
    }

    @Override
    protected boolean autoRefresh() {
        return true;
    }

    @Override
    protected void load() {
        runReadThen(this::fetch, this::render);
    }

    private Data fetch(IloSession s) throws Exception {
        Data d = new Data();
        RibclResult r = meter.fetch(s, "", "<GET_HOST_POWER_STATUS/><GET_HOST_POWER_SAVER_STATUS/>"
                + "<GET_SERVER_AUTO_PWR/><GET_PWREG/><GET_SERVER_POWER_ON_TIME/><GET_UID_STATUS/>"
                + "<GET_EMBEDDED_HEALTH/>", "GET_EMBEDDED_HEALTH_DATA");
        d.power = SecDom.attr(find(r, "GET_HOST_POWER"), "HOST_POWER");
        d.watts = DashboardPower.sample(r, d.power);
        d.saver = SecDom.attr(find(r, "GET_HOST_POWER_SAVER"), "HOST_POWER_SAVER");
        d.saverSupported = !d.saver.isEmpty();
        d.autoPower = SecDom.attr(find(r, "SERVER_AUTO_PWR"), "VALUE");
        d.autoSupported = !d.autoPower.isEmpty();
        d.efficiency = SecDom.text(find(r, "EFFICIENCY_MODE")).replace("\"", "");
        Element alert = find(r, "PWRALERT");
        d.pwreg = alert != null;
        d.alertType = SecDom.attr(alert, "TYPE");
        d.alertThreshold = SecDom.attr(alert, "THRESHOLD");
        d.alertDuration = SecDom.attr(alert, "DURATION");
        String minutes = SecDom.valueOf(r.data(), "SERVER_POWER_ON_MINUTES");
        try {
            d.powerOnMinutes = minutes.isEmpty() ? -1 : Long.parseLong(minutes);
        } catch (NumberFormatException e) {
            d.powerOnMinutes = -1;
        }
        d.uid = SecDom.attr(find(r, "GET_UID_STATUS"), "UID");
        d.uidSupported = !d.uid.isEmpty();
        return d;
    }

    private void render(Data d) {
        if (state == null) {
            state = addCard(getString(R.string.sec_power_state));
            watts = addCard(getString(R.string.sec_watt_title));
            addPowerActions();
            uidControls = controlGroup();
            saverControls = controlGroup();
            autoControls = controlGroup();
            alertControls = controlGroup();
        }
        state.removeAllViews();
        watts.removeAllViews();
        renderPower(watts, d.watts);
        boolean on = "ON".equalsIgnoreCase(d.power);
        state.addView(SecViews.row(this, getString(R.string.sec_ov_power),
                d.power.isEmpty() ? "—" : d.power, d.power.isEmpty() ? 0 : on ? SecViews.OK : SecViews.NEUTRAL));
        state.addView(SecViews.row(this, getString(R.string.sec_ov_poweron),
                d.powerOnMinutes < 0 ? "—" : SecViews.duration(d.powerOnMinutes)));
        if (shownUidSupported != d.uidSupported || !d.uid.equals(shownUid)) {
            shownUidSupported = d.uidSupported;
            shownUid = d.uid;
            uidControls.removeAllViews();
            if (d.uidSupported) {
                renderUid(d);
            }
        }
        if (d.saverSupported && (saverControls.getChildCount() == 0 || reloadSaver)) {
            reloadSaver = false;
            renderSaver(d);
        }
        if (d.autoSupported && (autoControls.getChildCount() == 0 || reloadAuto)) {
            reloadAuto = false;
            renderAuto(d);
        }
        if (d.pwreg && (alertControls.getChildCount() == 0 || reloadAlert)) {
            reloadAlert = false;
            renderAlert(d);
        }
    }

    private LinearLayout controlGroup() {
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        content.addView(group);
        return group;
    }

    private LinearLayout controlCard(LinearLayout group, int title) {
        group.removeAllViews();
        group.addView(SecViews.section(this, getString(title)));
        LinearLayout card = SecViews.card(this);
        group.addView(card);
        return card;
    }

    private void addPowerActions() {
        LinearLayout actions = addCard(getString(R.string.sec_power_actions));
        actions.addView(SecViews.note(this, getString(R.string.sec_power_warning)));
        addPowerButton(actions, R.string.sec_power_on, "<SET_HOST_POWER HOST_POWER=\"Yes\"/>");
        addPowerButton(actions, R.string.sec_power_off, "<SET_HOST_POWER HOST_POWER=\"No\"/>");
        addPowerButton(actions, R.string.sec_power_press, "<PRESS_PWR_BTN/>");
        addPowerButton(actions, R.string.sec_power_hold, "<HOLD_PWR_BTN/>");
        addPowerButton(actions, R.string.sec_power_cold, "<COLD_BOOT_SERVER/>");
        addPowerButton(actions, R.string.sec_power_warm, "<WARM_BOOT_SERVER/>");
        addPowerButton(actions, R.string.sec_power_reset, "<RESET_SERVER/>");
    }

    private void renderUid(Data d) {
        boolean uidOn = "ON".equalsIgnoreCase(d.uid);
        LinearLayout u = controlCard(uidControls, R.string.sec_ov_uid);
        u.addView(SecViews.row(this, getString(R.string.sec_uid_state), d.uid, uidOn ? SecViews.INFO : 0));
        u.addView(SecViews.button(this, getString(uidOn ? R.string.sec_uid_turn_off : R.string.sec_uid_turn_on),
                v -> writeNow(getString(R.string.sec_ov_uid),
                        write("SERVER_INFO", "<UID_CONTROL UID=\"" + (uidOn ? "No" : "Yes") + "\"/>"),
                        this::load)));
    }

    private void renderSaver(Data d) {
        LinearLayout c = controlCard(saverControls, R.string.sec_power_saver);
        SecForm form = new SecForm(this, c);
        form.choice("HOST_POWER_SAVER", getString(R.string.sec_power_saver), d.saver, SAVER_VALUES,
                new String[] {getString(R.string.sec_saver_1), getString(R.string.sec_saver_2),
                    getString(R.string.sec_saver_3), getString(R.string.sec_saver_4)}, SAVER_ALIASES);
        c.addView(SecViews.button(this, getString(R.string.sec_apply), v -> {
            String value = form.get("HOST_POWER_SAVER");
            if (value == null || form.changedFields().isEmpty()) {
                Toast.makeText(this, R.string.sec_no_change, Toast.LENGTH_SHORT).show();
                return;
            }
            confirmedWrite(getString(R.string.sec_power_saver_action),
                    write("SERVER_INFO", "<SET_HOST_POWER_SAVER HOST_POWER_SAVER=\"" + value + "\"/>"),
                    () -> {
                        reloadSaver = true;
                        load();
                    });
        }));
    }

    private void renderAuto(Data d) {
        LinearLayout c = controlCard(autoControls, R.string.sec_power_auto);
        SecForm form = new SecForm(this, c);
        List<String> values = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<String> aliases = new ArrayList<>();
        if (isIlo3()) {
            // iLO 3 : « No » = restaurer le dernier état (relu « RESTORE »), délais fixes dépréciés.
            values.addAll(Arrays.asList("No", "Yes", "Random"));
            labels.addAll(Arrays.asList(getString(R.string.sec_auto_restore), getString(R.string.sec_auto_yes),
                    getString(R.string.sec_auto_random_ilo3)));
            aliases.addAll(Arrays.asList("RESTORE", "Yes", "Random"));
        } else {
            values.addAll(Arrays.asList("No", "Yes", "15", "30", "45", "60", "Random"));
            labels.addAll(Arrays.asList(getString(R.string.sec_auto_no), getString(R.string.sec_auto_yes),
                    getString(R.string.sec_auto_delay, "15"), getString(R.string.sec_auto_delay, "30"),
                    getString(R.string.sec_auto_delay, "45"), getString(R.string.sec_auto_delay, "60"),
                    getString(R.string.sec_auto_random)));
            aliases.addAll(values);
        }
        form.choice("SERVER_AUTO_PWR", getString(R.string.sec_power_auto), d.autoPower,
                values.toArray(new String[0]), labels.toArray(new String[0]), aliases.toArray(new String[0]));
        c.addView(SecViews.button(this, getString(R.string.sec_apply), v -> {
            String value = form.get("SERVER_AUTO_PWR");
            if (value == null || form.changedFields().isEmpty()) {
                Toast.makeText(this, R.string.sec_no_change, Toast.LENGTH_SHORT).show();
                return;
            }
            confirmedWrite(getString(R.string.sec_power_auto_action),
                    write("SERVER_INFO", "<SET_SERVER_AUTO_PWR VALUE=\"" + value + "\"/>"),
                    () -> {
                        reloadAuto = true;
                        load();
                    });
        }));
    }

    private void renderAlert(Data d) {
        LinearLayout c = controlCard(alertControls, R.string.sec_power_alert);
        if (!d.efficiency.isEmpty()) {
            c.addView(SecViews.row(this, getString(R.string.sec_power_efficiency), d.efficiency));
        }
        SecForm form = new SecForm(this, c);
        SecForm.Field type = form.choice("TYPE", getString(R.string.sec_alert_type), d.alertType,
                new String[] {"DISABLED", "PEAK", "AVERAGE"},
                new String[] {getString(R.string.sec_alert_disabled), getString(R.string.sec_alert_peak),
                    getString(R.string.sec_alert_average)});
        SecForm.Field threshold = form.number("THRESHOLD", getString(R.string.sec_alert_threshold),
                d.alertThreshold);
        SecForm.Field duration = form.number("DURATION", getString(R.string.sec_alert_duration),
                d.alertDuration);
        c.addView(SecViews.button(this, getString(R.string.sec_apply), v -> {
            if (form.changedFields().isEmpty()) {
                Toast.makeText(this, R.string.sec_no_change, Toast.LENGTH_SHORT).show();
                return;
            }
            String t = form.get(type) != null ? form.get(type) : d.alertType;
            String body = "<SET_PWREG><PWRALERT TYPE=\"" + eu.lerenard.ilo.core.ribcl.RibclClient.escape(t)
                    + "\"/><PWRALERT_SETTINGS THRESHOLD=\""
                    + eu.lerenard.ilo.core.ribcl.RibclClient.escape(form.get(threshold)) + "\" DURATION=\""
                    + eu.lerenard.ilo.core.ribcl.RibclClient.escape(form.get(duration))
                    + "\"/></SET_PWREG>";
            confirmedWrite(getString(R.string.sec_power_alert_action), write("SERVER_INFO", body),
                    () -> {
                        reloadAlert = true;
                        load();
                    });
        }));
    }

    private void addPowerButton(LinearLayout parent, int labelRes, String command) {
        String label = getString(labelRes);
        parent.addView(SecViews.button(this, label,
                v -> confirmedWrite(label, write("SERVER_INFO", command), this::load)));
    }
}
