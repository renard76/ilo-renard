package eu.lerenard.ilo;

import android.view.View;
import android.widget.LinearLayout;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.w3c.dom.Element;

/**
 * Santé : {@code GET_EMBEDDED_HEALTH}. Les sections (ventilateurs, températures, alimentations,
 * processeurs, mémoire, réseau, stockage, firmwares…) sont rendues génériquement, car leur contenu diffère
 * d'une génération d'iLO et d'un modèle de serveur à l'autre ; chaque état est coloré.
 */
public class HealthActivity extends SecBaseActivity {

    private static final String[] TITLE_TAGS = {
        "LABEL", "NAME", "FIRMWARE_NAME", "LOCATION", "MEMORY_LOCATION", "SOCKET", "NETWORK_PORT", "PORT"};

    @Override
    protected int titleRes() {
        return R.string.sec_health;
    }

    @Override
    protected boolean autoRefresh() {
        return true;
    }

    @Override
    protected void load() {
        runReadThen(s -> ribcl(s, read("SERVER_INFO", "GET_EMBEDDED_HEALTH")), this::render);
    }

    private void render(RibclResult r) {
        content.removeAllViews();
        Element root = find(r, "GET_EMBEDDED_HEALTH_DATA");
        if (root == null) {
            showStatus(getString(R.string.sec_health_empty), SecViews.NEUTRAL);
            return;
        }
        // Résumé d'abord, puis les sections détaillées dans l'ordre de l'iLO.
        for (Element section : SecDom.children(root)) {
            if (section.getTagName().equalsIgnoreCase("HEALTH_AT_A_GLANCE")) {
                renderGlance(section);
            }
        }
        for (Element section : SecDom.children(root)) {
            if (!section.getTagName().equalsIgnoreCase("HEALTH_AT_A_GLANCE")) {
                renderSection(section);
            }
        }
    }

    private void renderGlance(Element section) {
        LinearLayout c = addCard(SecLabels.of(this, section.getTagName()));
        for (Element e : SecDom.children(section)) {
            String status = SecDom.attr(e, "STATUS");
            String redundancy = SecDom.attr(e, "REDUNDANCY");
            String shown = !status.isEmpty() ? status : redundancy;
            String label = SecLabels.of(this, e.getTagName()) + (status.isEmpty() && !redundancy.isEmpty()
                    ? " (" + getString(R.string.sec_health_redundancy) + ")" : "");
            c.addView(SecViews.row(this, label, shown.isEmpty() ? SecDom.summary(e) : shown,
                    SecViews.statusColor(shown)));
        }
    }

    private void renderSection(Element section) {
        content.addView(SecViews.section(this, SecLabels.of(this, section.getTagName())));
        List<Element> kids = SecDom.children(section);
        if (kids.isEmpty()) {
            LinearLayout c = SecViews.card(this);
            c.addView(SecViews.note(this, getString(R.string.sec_health_none)));
            content.addView(c);
            return;
        }
        List<Element> records = new ArrayList<>();
        List<Element> plain = new ArrayList<>();
        collect(section, records, plain);
        if (!plain.isEmpty()) {
            LinearLayout c = SecViews.card(this);
            for (Element e : plain) {
                c.addView(valueRow(SecLabels.of(this, e.getTagName()), e));
            }
            content.addView(c);
        }
        int index = 0;
        for (Element rec : records) {
            index++;
            LinearLayout c = SecViews.card(this);
            renderRecord(c, rec, index);
            content.addView(c);
        }
    }

    /**
     * Sépare les enfants en « enregistrements » (éléments portant eux-mêmes des éléments : un ventilateur, un
     * processeur…) et en lignes simples. Un enregistrement qui n'enveloppe que d'autres enregistrements
     * (ex. {@code MEMORY_COMPONENTS}) est déplié.
     */
    private static void collect(Element parent, List<Element> records, List<Element> plain) {
        for (Element k : SecDom.children(parent)) {
            List<Element> sub = SecDom.children(k);
            if (sub.isEmpty()) {
                plain.add(k);
                continue;
            }
            boolean wrapper = true;
            for (Element s : sub) {
                if (SecDom.children(s).isEmpty()) {
                    wrapper = false;
                    break;
                }
            }
            if (wrapper) {
                collect(k, records, plain);
            } else {
                records.add(k);
            }
        }
    }

    private void renderRecord(LinearLayout card, Element rec, int index) {
        Element titleEl = titleElement(rec);
        String title = titleEl == null ? "" : SecDom.value(titleEl).trim();
        if (title.isEmpty()) {
            title = SecLabels.of(this, rec.getTagName()) + " " + index;
        }
        Element statusEl = null;
        for (Element c : SecDom.children(rec)) {
            if (c.getTagName().equalsIgnoreCase("STATUS")) {
                statusEl = c;
                break;
            }
        }
        String status = SecDom.value(statusEl);
        card.addView(SecViews.row(this, title, status, status.isEmpty() ? 0 : SecViews.statusColor(status)));
        addGauge(card, rec, status);
        for (Element f : SecDom.children(rec)) {
            if (f == titleEl || f == statusEl) {
                continue;
            }
            addValueRows(card, SecLabels.of(this, f.getTagName()), f);
        }
    }

    private void addGauge(LinearLayout card, Element record, String status) {
        Element reading;
        int max;
        if (record.getTagName().equalsIgnoreCase("FAN")) {
            reading = SecDom.first(record, "SPEED");
            if (!SecDom.attr(reading, "UNIT").equalsIgnoreCase("Percentage")) {
                return;
            }
            max = 100;
        } else if (record.getTagName().equalsIgnoreCase("TEMP")) {
            reading = SecDom.first(record, "CURRENTREADING");
            Element limit = SecDom.first(record, "CRITICAL");
            if (!SecDom.attr(reading, "UNIT").equalsIgnoreCase("Celsius")
                    || !SecDom.attr(limit, "UNIT").equalsIgnoreCase("Celsius")) {
                return;
            }
            max = integerValue(limit);
        } else {
            return;
        }
        int value = integerValue(reading);
        if (max > 0 && value >= 0) {
            card.addView(SecViews.gauge(this, value, max, SecViews.statusColor(status)));
        }
    }

    private static int integerValue(Element e) {
        try {
            return Integer.parseInt(SecDom.attr(e, "VALUE"));
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static Element titleElement(Element rec) {
        for (String t : TITLE_TAGS) {
            for (Element c : SecDom.children(rec)) {
                if (c.getTagName().equalsIgnoreCase(t) && !SecDom.value(c).trim().isEmpty()) {
                    return c;
                }
            }
        }
        return null;
    }

    /** Ajoute une ligne pour un élément ; les éléments imbriqués sont dépliés avec leur chemin. */
    private void addValueRows(LinearLayout card, String label, Element e) {
        List<Element> sub = SecDom.children(e);
        if (sub.isEmpty()) {
            card.addView(valueRow(label, e));
            return;
        }
        for (Element s : sub) {
            addValueRows(card, label + " › " + SecLabels.of(this, s.getTagName()), s);
        }
    }

    private View valueRow(String label, Element e) {
        String unit = SecDom.attr(e, "UNIT");
        String value = SecDom.summary(e);
        if (!unit.isEmpty() && SecDom.hasAttr(e, "VALUE")) {
            value = value + " " + unitSymbol(unit);
        }
        boolean isStatus = e.getTagName().toUpperCase(Locale.ROOT).contains("STATUS") || SecDom.hasAttr(e, "STATUS");
        if (SecDom.hasAttr(e, "STATUS") && !SecDom.hasAttr(e, "VALUE")) {
            value = SecDom.attr(e, "STATUS");
        }
        return SecViews.row(this, label, value, isStatus ? SecViews.statusColor(value) : 0);
    }

    private static String unitSymbol(String unit) {
        if (unit.equalsIgnoreCase("Celsius")) {
            return "°C";
        }
        if (unit.equalsIgnoreCase("Percentage")) {
            return "%";
        }
        if (unit.equalsIgnoreCase("Watts")) {
            return "W";
        }
        return unit;
    }
}
