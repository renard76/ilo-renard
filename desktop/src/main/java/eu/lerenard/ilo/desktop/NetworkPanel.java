package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.model.NetworkSettings;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;

/** Réglages réseau de l'iLO, en lecture seule. */
final class NetworkPanel implements DashboardPanel {
    private final ServerContext ctx;
    private final DefaultTableModel model = Ui.readOnlyModel(I18n.f("Paramètre"), I18n.f("Valeur"));
    private final JPanel root = new JPanel(new BorderLayout());

    NetworkPanel(ServerContext ctx) {
        this.ctx = ctx;
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton refresh = new JButton(I18n.f("Actualiser"));
        refresh.addActionListener(e -> load());
        bar.add(refresh);
        bar.add(new javax.swing.JLabel(I18n.f("Lecture seule : aucune modification du réseau de l'iLO depuis cette application.")));
        root.add(bar, BorderLayout.NORTH);
        JTable table = new JTable(model);
        table.getColumnModel().getColumn(0).setPreferredWidth(240);
        table.getColumnModel().getColumn(1).setPreferredWidth(480);
        root.add(new JScrollPane(table), BorderLayout.CENTER);
    }

    @Override
    public JComponent component() {
        return root;
    }

    @Override
    public void load() {
        ctx.io(s -> NetworkSettings.parse(s.ribcl("<RIB_INFO MODE=\"read\"><GET_NETWORK_SETTINGS/></RIB_INFO>")),
                this::show, ctx::fail);
    }

    private void show(NetworkSettings n) {
        model.setRowCount(0);
        row(I18n.f("Adresse IPv4"), n.ipAddress());
        row(I18n.f("Masque"), n.subnetMask());
        row(I18n.f("Passerelle"), n.gateway());
        row(I18n.f("Nom DNS"), n.dnsName());
        row(I18n.f("Domaine"), n.domainName());
        row("DNS primaire", n.primaryDns());
        row("DNS secondaire", n.secondaryDns());
        row(I18n.f("Adresse MAC"), n.macAddress());
        row("DHCP", bool(n.dhcpEnabled()));
        row(I18n.f("NIC activée"), bool(n.nicEnabled()));
        row(I18n.f("Port partagé"), bool(n.sharedNetworkPort()));
        row("VLAN", n.vlanEnabled() == null ? null : bool(n.vlanEnabled()) + (n.vlanId() == null ? "" : " (" + n.vlanId() + ")"));
        row(I18n.f("Vitesse"), n.nicSpeed());
        row("WINS primaire", n.primaryWins());
        row("SNTP 1", n.sntpServer1());
        row("SNTP 2", n.sntpServer2());
        row(I18n.f("Fuseau horaire"), n.timezone());
        for (NetworkSettings.Route r : n.staticRoutes()) {
            row(I18n.f("Route statique"), r.destination() + " / " + r.mask() + " via " + r.gateway());
        }
        for (NetworkSettings.Ipv6Address a : n.ipv6Addresses()) {
            row("IPv6", a.address() + "/" + a.prefixLength() + " (" + a.source() + ", " + a.status() + ")");
        }
        for (Map.Entry<String, String> e : n.all().entrySet()) {
            row("[" + e.getKey() + "]", e.getValue());
        }
    }

    private void row(String k, String v) {
        if (v != null && !v.isEmpty()) {
            model.addRow(new Object[] {k, v});
        }
    }

    private static String bool(Boolean b) {
        return b == null ? null : b ? "Oui" : "Non";
    }
}
