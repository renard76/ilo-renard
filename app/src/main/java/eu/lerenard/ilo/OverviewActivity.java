package eu.lerenard.ilo;

import android.widget.LinearLayout;
import eu.lerenard.ilo.core.Detect;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.List;
import org.w3c.dom.Element;

/** Vue d'ensemble : modèle, nom, alimentation, UID, durée sous tension, firmware, licence, santé. */
public class OverviewActivity extends PowerDashboardActivity {

    private boolean modelProbed;
    private String detectedModel = "";

    private static final class Data {
        String model = "";
        String name = "";
        String power = "";
        String uid = "";
        long powerOnMinutes = -1;
        String firmware = "";
        String firmwareDate = "";
        String processor = "";
        String license = "";
        DashboardPower.Sample watts;
        final List<String[]> health = new ArrayList<>();
    }

    @Override
    protected int titleRes() {
        return R.string.sec_overview;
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
        RibclResult r = meter.fetch(s, read("RIB_INFO", "GET_FW_VERSION"),
                "<GET_SERVER_NAME/><GET_HOST_POWER_STATUS/><GET_UID_STATUS/><GET_SERVER_POWER_ON_TIME/>"
                        + (isIlo3() ? "<GET_PRODUCT_NAME/>" : "") + "<GET_EMBEDDED_HEALTH/>",
                "GET_EMBEDDED_HEALTH_DATA");
        d.name = SecDom.valueOf(r.data(), "SERVER_NAME");
        d.power = SecDom.attr(find(r, "GET_HOST_POWER"), "HOST_POWER");
        d.uid = SecDom.attr(find(r, "GET_UID_STATUS"), "UID");
        d.watts = DashboardPower.sample(r, d.power);
        String minutes = SecDom.valueOf(r.data(), "SERVER_POWER_ON_MINUTES");
        if (!minutes.isEmpty()) {
            try {
                d.powerOnMinutes = Long.parseLong(minutes);
            } catch (NumberFormatException ignored) {
                d.powerOnMinutes = -1;
            }
        }
        Element fw = find(r, "GET_FW_VERSION");
        d.firmware = SecDom.attr(fw, "FIRMWARE_VERSION");
        d.firmwareDate = SecDom.attr(fw, "FIRMWARE_DATE");
        d.processor = SecDom.attr(fw, "MANAGEMENT_PROCESSOR");
        d.license = SecDom.attr(fw, "LICENSE_TYPE");
        d.model = SecDom.valueOf(r.data(), "PRODUCT_NAME");
        if (d.model.isEmpty()) {
            if (!modelProbed) {
                modelProbed = true;
                try {
                    Detect.Result detected = Detect.probe(server.host);
                    detectedModel = detected.model == null ? "" : detected.model;
                } catch (java.io.IOException ignored) {
                    // This is static metadata; leave it unknown if detection is unavailable.
                }
            }
            d.model = detectedModel;
        }
        Element glance = find(r, "HEALTH_AT_A_GLANCE");
        for (Element e : SecDom.children(glance)) {
            String status = SecDom.attr(e, "STATUS");
            if (!status.isEmpty()) {
                d.health.add(new String[] {e.getTagName(), status});
            }
        }
        return d;
    }

    private void render(Data d) {
        content.removeAllViews();
        LinearLayout c = addCard(getString(R.string.sec_ov_server));
        c.addView(SecViews.row(this, getString(R.string.sec_ov_model), orDash(d.model)));
        c.addView(SecViews.row(this, getString(R.string.sec_ov_name), orDash(d.name)));
        int powerColor = d.power.isEmpty() ? 0 : "ON".equalsIgnoreCase(d.power) ? SecViews.OK : SecViews.NEUTRAL;
        c.addView(SecViews.row(this, getString(R.string.sec_ov_power), orDash(d.power), powerColor));
        c.addView(SecViews.row(this, getString(R.string.sec_ov_uid), orDash(d.uid)));
        c.addView(SecViews.row(this, getString(R.string.sec_ov_poweron),
                d.powerOnMinutes < 0 ? "—" : SecViews.duration(d.powerOnMinutes)));
        renderPower(addCard(getString(R.string.sec_watt_title)), d.watts);

        LinearLayout i = addCard(getString(R.string.sec_ov_ilo));
        i.addView(SecViews.row(this, getString(R.string.sec_ov_processor),
                d.processor.isEmpty() ? (isIlo2() ? "iLO 2" : "iLO 3") : d.processor));
        i.addView(SecViews.row(this, getString(R.string.sec_ov_firmware), orDash(d.firmware)));
        i.addView(SecViews.row(this, getString(R.string.sec_ov_firmware_date), orDash(d.firmwareDate)));
        i.addView(SecViews.row(this, getString(R.string.sec_ov_license), orDash(d.license)));
        i.addView(SecViews.row(this, getString(R.string.sec_ov_address), server.host));

        if (!d.health.isEmpty()) {
            LinearLayout h = addCard(getString(R.string.sec_ov_health));
            for (String[] e : d.health) {
                h.addView(SecViews.row(this, SecLabels.of(this, e[0]), e[1], SecViews.statusColor(e[1])));
            }
        }
    }

    private static String orDash(String s) {
        return s == null || s.isEmpty() ? "—" : s;
    }
}
