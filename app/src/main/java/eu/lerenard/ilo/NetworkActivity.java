package eu.lerenard.ilo;

import android.widget.LinearLayout;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import org.w3c.dom.Element;

/**
 * Réseau, en lecture seule : {@code GET_NETWORK_SETTINGS} (NIC dédiée ou partagée, VLAN, DHCP, DNS, WINS,
 * SNTP, IPv4, routes statiques). Aucune écriture de configuration réseau.
 */
public class NetworkActivity extends SecBaseActivity {

    @Override
    protected int titleRes() {
        return R.string.sec_network;
    }

    @Override
    protected void load() {
        run(s -> ribcl(s, read("RIB_INFO", "GET_NETWORK_SETTINGS")), this::render);
    }

    private void render(RibclResult r) {
        content.removeAllViews();
        Element root = find(r, "GET_NETWORK_SETTINGS");
        if (root == null) {
            showStatus(getString(R.string.sec_err_empty), SecViews.NEUTRAL);
            return;
        }
        LinearLayout c = addCard(null);
        for (Element e : SecDom.children(root)) {
            String tag = e.getTagName();
            String value = SecDom.summary(e);
            // L'iLO 2 relit le VLAN sous forme d'attribut : VLAN ENABLED="N"
            if (tag.equalsIgnoreCase("VLAN") && SecDom.hasAttr(e, "ENABLED")) {
                value = SecDom.attr(e, "ENABLED");
            }
            c.addView(SecViews.row(this, SecLabels.of(this, tag), value));
        }
    }
}
