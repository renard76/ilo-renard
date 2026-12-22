package eu.lerenard.ilo;

import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;

/**
 * Démarrage : amorçage unique ({@code GET/SET_ONE_TIME_BOOT}) et ordre de démarrage persistant
 * ({@code GET/SET_PERSISTENT_BOOT}). L'iLO 2 relit l'ordre sous forme d'attributs numérotés
 * ({@code CDROM="1" FLOPPY="2"…}), l'iLO 3 sous forme d'éléments {@code DEVICE} ordonnés.
 */
public class BootActivity extends SecBaseActivity {

    private static final class Data {
        String oneTime = "";
        boolean oneTimeSupported;
        boolean persistentSupported;
        final List<String> order = new ArrayList<>();
    }

    private final List<String> order = new ArrayList<>();
    private LinearLayout orderBox;

    @Override
    protected int titleRes() {
        return R.string.sec_boot;
    }

    @Override
    protected void load() {
        run(this::fetch, this::render);
    }

    private Data fetch(IloSession s) throws Exception {
        Data d = new Data();
        // Un seul échange : l'iLO 2 met environ 6 s à ouvrir chaque connexion RIBCL.
        RibclResult all = null;
        try {
            all = ribcl(s, "<SERVER_INFO MODE=\"read\"><GET_ONE_TIME_BOOT/><GET_PERSISTENT_BOOT/></SERVER_INFO>");
        } catch (RibclError e) {
            all = null; // une commande refusée : repli sur un échange par commande
        }
        RibclResult r = all != null ? all : optional(s, read("SERVER_INFO", "GET_ONE_TIME_BOOT"));
        d.oneTimeSupported = r != null;
        Element bt = find(r, "BOOT_TYPE");
        d.oneTime = SecDom.hasAttr(bt, "VALUE") ? SecDom.attr(bt, "VALUE") : SecDom.attr(bt, "DEVICE");
        r = all != null ? all : optional(s, read("SERVER_INFO", "GET_PERSISTENT_BOOT"));
        d.persistentSupported = r != null;
        Element pb = find(r, "PERSISTENT_BOOT", "GET_PERSISTENT_BOOT");
        if (pb != null) {
            List<Element> devices = SecDom.all(pb, "DEVICE");
            if (!devices.isEmpty()) {
                for (Element e : devices) {
                    d.order.add(SecDom.value(e).toUpperCase(Locale.ROOT));
                }
            } else {
                TreeMap<Integer, String> byRank = new TreeMap<>();
                NamedNodeMap m = pb.getAttributes();
                for (int i = 0; i < m.getLength(); i++) {
                    try {
                        byRank.put(Integer.parseInt(m.item(i).getNodeValue().trim()),
                                m.item(i).getNodeName().toUpperCase(Locale.ROOT));
                    } catch (NumberFormatException ignored) {
                        // attribut sans rang numérique : ignoré
                    }
                }
                d.order.addAll(byRank.values());
            }
        }
        return d;
    }

    private String deviceLabel(String device) {
        switch (device.toUpperCase(Locale.ROOT)) {
            case "NORMAL":
                return getString(R.string.sec_boot_normal);
            case "FLOPPY":
                return getString(R.string.sec_boot_floppy);
            case "CDROM":
                return getString(R.string.sec_boot_cdrom);
            case "HDD":
                return getString(R.string.sec_boot_hdd);
            case "USB":
                return getString(R.string.sec_boot_usb);
            case "NETWORK":
                return getString(R.string.sec_boot_network);
            case "RBSU":
                return getString(R.string.sec_boot_rbsu);
            default:
                return device;
        }
    }

    private void render(Data d) {
        content.removeAllViews();
        if (d.oneTimeSupported) {
            LinearLayout c = addCard(getString(R.string.sec_boot_once));
            c.addView(SecViews.note(this, getString(R.string.sec_boot_once_help)));
            List<String> values = new ArrayList<>();
            values.add("NORMAL");
            values.add("FLOPPY");
            values.add("CDROM");
            values.add("HDD");
            values.add("USB");
            values.add("NETWORK");
            if (isIlo3()) {
                values.add("RBSU");
            }
            String[] labels = new String[values.size()];
            for (int i = 0; i < labels.length; i++) {
                labels[i] = deviceLabel(values.get(i));
            }
            SecForm form = new SecForm(this, c);
            form.choice("ONE_TIME_BOOT", getString(R.string.sec_boot_once), d.oneTime,
                    values.toArray(new String[0]), labels);
            c.addView(SecViews.button(this, getString(R.string.sec_apply), v -> {
                String value = form.get("ONE_TIME_BOOT");
                if (value == null || form.changedFields().isEmpty()) {
                    Toast.makeText(this, R.string.sec_no_change, Toast.LENGTH_SHORT).show();
                    return;
                }
                writeNow(getString(R.string.sec_boot_once),
                        write("SERVER_INFO", "<SET_ONE_TIME_BOOT value=\"" + value + "\"/>"), this::load);
            }));
        }
        if (d.persistentSupported) {
            LinearLayout c = addCard(getString(R.string.sec_boot_order));
            c.addView(SecViews.note(this, getString(R.string.sec_boot_order_help)));
            order.clear();
            order.addAll(d.order);
            orderBox = new LinearLayout(this);
            orderBox.setOrientation(LinearLayout.VERTICAL);
            c.addView(orderBox);
            redrawOrder();
            final List<String> original = new ArrayList<>(d.order);
            c.addView(SecViews.button(this, getString(R.string.sec_apply), v -> {
                if (order.equals(original)) {
                    Toast.makeText(this, R.string.sec_no_change, Toast.LENGTH_SHORT).show();
                    return;
                }
                StringBuilder b = new StringBuilder("<SET_PERSISTENT_BOOT>");
                for (String dev : order) {
                    b.append("<DEVICE value=\"").append(dev).append("\"/>");
                }
                b.append("</SET_PERSISTENT_BOOT>");
                writeNow(getString(R.string.sec_boot_order), write("SERVER_INFO", b.toString()), this::load);
            }));
        }
        if (!d.oneTimeSupported && !d.persistentSupported) {
            showStatus(getString(R.string.sec_err_unsupported), SecViews.NEUTRAL);
        }
    }

    private void redrawOrder() {
        orderBox.removeAllViews();
        for (int i = 0; i < order.size(); i++) {
            final int idx = i;
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView t = SecViews.text(this, (i + 1) + ". " + deviceLabel(order.get(i)), 15, SecViews.TEXT, false);
            line.addView(t, new LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            line.addView(moveButton("▲", idx, -1));
            line.addView(moveButton("▼", idx, 1));
            orderBox.addView(line);
        }
    }

    private Button moveButton(String symbol, int idx, int delta) {
        Button b = new Button(this);
        b.setText(symbol);
        b.setEnabled(idx + delta >= 0 && idx + delta < order.size());
        b.setOnClickListener((View v) -> {
            Collections.swap(order, idx, idx + delta);
            redrawOrder();
        });
        return b;
    }
}
