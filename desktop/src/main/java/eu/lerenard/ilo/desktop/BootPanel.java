package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.model.BootOrder;
import eu.lerenard.ilo.core.model.CommandFailedException;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;

/** Démarrage : amorçage unique et ordre de démarrage persistant, en lecture seule. */
final class BootPanel implements DashboardPanel {
    private final ServerContext ctx;
    private final KeyValuePanel kv = new KeyValuePanel();
    private final JPanel root = new JPanel(new BorderLayout());

    /** Résultat des deux lectures : {@code null} = non pris en charge par cette iLO. */
    private static final class Data {
        String oneTime;
        List<String> persistent;
    }

    BootPanel(ServerContext ctx) {
        this.ctx = ctx;
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton refresh = new JButton(I18n.t("pa.boot.refresh"));
        refresh.addActionListener(e -> load());
        bar.add(refresh);
        bar.add(new JLabel(I18n.t("pa.boot.readonly")));
        root.add(bar, BorderLayout.NORTH);
        root.add(new JScrollPane(kv), BorderLayout.CENTER);
    }

    @Override
    public JComponent component() {
        return root;
    }

    @Override
    public void load() {
        ctx.io(s -> {
            Data d = new Data();
            try {
                d.oneTime = BootOrder.parseOneTime(s.ribcl("<SERVER_INFO MODE=\"read\"><GET_ONE_TIME_BOOT/></SERVER_INFO>"));
            } catch (CommandFailedException e) {
                if (!e.isUnsupported()) {
                    throw e;
                }
            }
            try {
                d.persistent = BootOrder.parsePersistent(
                        s.ribcl("<SERVER_INFO MODE=\"read\"><GET_PERSISTENT_BOOT/></SERVER_INFO>"));
            } catch (CommandFailedException e) {
                if (!e.isUnsupported()) {
                    throw e;
                }
            }
            return d;
        }, this::show, ctx::fail);
    }

    private void show(Data d) {
        kv.clear();
        kv.title(I18n.t("pa.boot.one_time"));
        kv.add(I18n.t("pa.boot.next"), d.oneTime == null ? I18n.t("pa.boot.unsupported") : label(d.oneTime));
        kv.title(I18n.t("pa.boot.persistent"));
        if (d.persistent == null) {
            kv.add(I18n.t("pa.boot.order"), I18n.t("pa.boot.unsupported"));
        } else {
            List<String> l = new ArrayList<>(d.persistent);
            for (int i = 0; i < l.size(); i++) {
                kv.add(String.valueOf(i + 1) + ".", label(l.get(i)));
            }
            if (l.isEmpty()) {
                kv.add(I18n.t("pa.boot.order"), I18n.t("pa.boot.none"));
            }
        }
        kv.done();
    }

    static String label(String device) {
        if (device == null || device.isEmpty()) {
            return "—";
        }
        switch (device.toUpperCase(Locale.ROOT)) {
            case "NORMAL": return I18n.t("pa.boot.normal");
            case "FLOPPY": return I18n.t("pa.boot.floppy");
            case "CDROM": return I18n.t("pa.boot.cdrom");
            case "HDD": return I18n.t("pa.boot.hdd");
            case "USB": return I18n.t("pa.boot.usb");
            case "NETWORK": return I18n.t("pa.boot.network");
            case "RBSU": return I18n.t("pa.boot.rbsu");
            default: return device;
        }
    }
}
