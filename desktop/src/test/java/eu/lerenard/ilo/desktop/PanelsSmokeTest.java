package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.lo100.Lo100Status.PowerAccess;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTable;
import org.junit.Test;

/** Panneaux Swing sans affichage (headless) : données simulées, rendu complet, aucune exception. */
public class PanelsSmokeTest {
    private static final String CORE = FakeSession.ok(
            "<GET_FW_VERSION FIRMWARE_VERSION=\"1.94\" FIRMWARE_DATE=\"Dec 06 2020\" MANAGEMENT_PROCESSOR=\"iLO3\" "
                    + "LICENSE_TYPE=\"iLO 3 Advanced\"/><SERVER_NAME VALUE=\"ml110-G7\"/>"
                    + "<GET_HOST_POWER HOST_POWER=\"ON\"/><GET_UID_STATUS UID=\"OFF\"/>"
                    + "<SERVER_POWER_ON_MINUTES VALUE=\"13737\"/>"
                    + "<GET_PRODUCT_NAME><PRODUCT_NAME VALUE=\"ProLiant ML110 G7\"/></GET_PRODUCT_NAME>");
    private static final String HEALTH = FakeSession.ok(
            "<GET_EMBEDDED_HEALTH_DATA><FANS><FAN><ZONE VALUE=\"System\"/><LABEL VALUE=\"Fan 1\"/>"
                    + "<STATUS VALUE=\"OK\"/><SPEED VALUE=\"31\" UNIT=\"Percentage\"/></FAN></FANS>"
                    + "<TEMPERATURE><TEMP><LABEL VALUE=\"Inlet\"/><LOCATION VALUE=\"Ambient\"/><STATUS VALUE=\"Degraded\"/>"
                    + "<CURRENTREADING VALUE=\"44\" UNIT=\"Celsius\"/><CAUTION VALUE=\"42\" UNIT=\"Celsius\"/>"
                    + "<CRITICAL VALUE=\"46\" UNIT=\"Celsius\"/></TEMP></TEMPERATURE>"
                    + "<POWER_SUPPLIES><POWER_SUPPLY_SUMMARY><PRESENT_POWER_READING VALUE=\"121 Watts\"/>"
                    + "</POWER_SUPPLY_SUMMARY><SUPPLY><LABEL VALUE=\"Power Supply 1\"/><STATUS VALUE=\"OK\"/></SUPPLY>"
                    + "</POWER_SUPPLIES><HEALTH_AT_A_GLANCE><FANS STATUS=\"OK\"/><TEMPERATURE STATUS=\"Degraded\"/>"
                    + "</HEALTH_AT_A_GLANCE></GET_EMBEDDED_HEALTH_DATA>");
    private static final String LOG = FakeSession.ok(
            "<EVENT_LOG DESCRIPTION=\"Integrated Management Log\">"
                    + "<EVENT SEVERITY=\"Caution\" CLASS=\"POST Message\" LAST_UPDATE=\"12/29/2023 22:25\" "
                    + "INITIAL_UPDATE=\"12/29/2023 22:25\" COUNT=\"1\" DESCRIPTION=\"POST Error: 1785\"/>"
                    + "<EVENT SEVERITY=\"Informational\" CLASS=\"iLO 3\" LAST_UPDATE=\"12/31/2023 15:54\" "
                    + "INITIAL_UPDATE=\"12/31/2023 15:54\" COUNT=\"2\" DESCRIPTION=\"Server power restored\"/></EVENT_LOG>");

    private static final FakeSession.Handler HANDLER = block -> {
        if (block.contains("GET_FW_VERSION")) {
            return CORE;
        }
        if (block.contains("GET_EMBEDDED_HEALTH")) {
            return HEALTH;
        }
        if (block.contains("GET_EVENT_LOG")) {
            return LOG;
        }
        if (block.contains("GET_NETWORK_SETTINGS")) {
            return FakeSession.ok("<GET_NETWORK_SETTINGS><ENABLE_NIC VALUE=\"Y\"/><DHCP_ENABLE VALUE=\"Y\"/>"
                    + "<IP_ADDRESS VALUE=\"192.168.1.238\"/><SUBNET_MASK VALUE=\"255.255.255.0\"/></GET_NETWORK_SETTINGS>");
        }
        if (block.contains("GET_ONE_TIME_BOOT")) {
            return FakeSession.ok("<GET_ONE_TIME_BOOT><BOOT_TYPE VALUE=\"NORMAL\"/></GET_ONE_TIME_BOOT>");
        }
        if (block.contains("GET_PERSISTENT_BOOT")) {
            return FakeSession.ok("<GET_PERSISTENT_BOOT><DEVICE value=\"CDROM\"/><DEVICE value=\"HDD\"/></GET_PERSISTENT_BOOT>");
        }
        if (block.contains("GET_VM_STATUS")) {
            return FakeSession.ok("<GET_VM_STATUS VM_APPLET=\"DISCONNECTED\" DEVICE=\"CDROM\" BOOT_OPTION=\"NO_BOOT\" "
                    + "WRITE_PROTECT=\"NO\" IMAGE_INSERTED=\"YES\" IMAGE_URL=\"http://u:pw@nas/x.iso\"/>");
        }
        if (block.contains("MODE=\"write\"")) {
            return FakeSession.ok("");
        }
        return FakeSession.UNSUPPORTED;
    };

    /** Contexte synchrone : le travail s'exécute tout de suite avec une session simulée. */
    private static final class Ctx implements ServerContext {
        Generation generation = Generation.ILO3;
        final List<String> statuses = new ArrayList<>();
        final List<Throwable> failures = new ArrayList<>();
        final List<FakeSession> sessions = new ArrayList<>();
        Snapshot last;

        @Override
        public String serverName() {
            return "Atelier";
        }

        @Override
        public Generation generation() {
            return generation;
        }

        @Override
        public Component dialogParent() {
            return null;
        }

        @Override
        public Snapshot last() {
            return last;
        }

        @Override
        public List<PowerHistory.Sample> history() {
            List<PowerHistory.Sample> l = new ArrayList<>();
            PowerHistory h = new PowerHistory(10);
            h.add(1_000, 100);
            h.add(16_000, 140);
            h.add(31_000, 120);
            l.addAll(h.copy());
            return l;
        }

        @Override
        public <T> void io(IoCall<T> call, Consumer<T> ok, Consumer<Throwable> failed) {
            IloServer s = new IloServer();
            s.host = "x";
            s.generation = Generation.ILO3;
            FakeSession fs = new FakeSession(s, HANDLER);
            sessions.add(fs);
            try {
                ok.accept(call.apply(fs));
            } catch (IOException e) {
                failed.accept(e);
            } finally {
                fs.close();
            }
        }

        @Override
        public <T> void direct(ServerBackend.ServerCall<T> call, Consumer<T> ok, Consumer<Throwable> failed) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void refresh() {
        }

        @Override
        public void status(String text) {
            statuses.add(text);
        }

        @Override
        public void fail(Throwable t) {
            failures.add(t);
        }
    }

    private static void render(JComponent c) {
        c.setSize(900, 560);
        layoutAll(c);
        BufferedImage img = new BufferedImage(900, 560, BufferedImage.TYPE_INT_RGB);
        c.printAll(img.getGraphics());
    }

    private static void layoutAll(Component c) {
        c.doLayout();
        if (c instanceof Container) {
            for (Component k : ((Container) c).getComponents()) {
                layoutAll(k);
            }
        }
    }

    private static JTable table(Component c) {
        if (c instanceof JTable) {
            return (JTable) c;
        }
        if (c instanceof Container) {
            for (Component k : ((Container) c).getComponents()) {
                JTable t = table(k);
                if (t != null) {
                    return t;
                }
            }
        }
        return null;
    }

    private static boolean hasLabel(Component c, String text) {
        if (c instanceof JLabel && ((JLabel) c).getText() != null && ((JLabel) c).getText().contains(text)) {
            return true;
        }
        if (c instanceof Container) {
            for (Component k : ((Container) c).getComponents()) {
                if (hasLabel(k, text)) {
                    return true;
                }
            }
        }
        return false;
    }

    private Snapshot snapshot() throws Exception {
        IloServer s = new IloServer();
        s.id = "x";
        s.host = "x";
        s.user = "u";
        s.password = "p";
        s.pinnedCertSha256 = "00";
        s.generation = Generation.ILO3;
        ServerBackend b = new ServerBackend(s, srv -> new FakeSession(srv, HANDLER),
                new RibclSnapshotSource(Generation.ILO3, srv -> new FakeSession(srv, HANDLER), h -> null));
        b.cycle();
        return b.last();
    }

    @Test
    public void overviewHealthAndPowerRender() throws Exception {
        Ctx ctx = new Ctx();
        Snapshot s = snapshot();
        assertNotNull(s);
        ctx.last = s;
        OverviewPanel o = new OverviewPanel(ctx, "192.168.1.238");
        HealthPanel h = new HealthPanel();
        PowerPanel p = new PowerPanel(ctx);
        o.onSnapshot(s);
        h.onSnapshot(s);
        p.onSnapshot(s);
        render(o.component());
        render(h.component());
        render(p.component());
        assertTrue(hasLabel(o.component(), "ProLiant ML110 G7"));
        assertTrue(hasLabel(o.component(), "121 W"));
        assertTrue(hasLabel(o.component(), "Allumé"));
        assertEquals(4, table(h.component()).getRowCount()); // ventilateur, température, alimentation, résumé
        List<javax.swing.JButton> buttons = new ArrayList<>();
        collect(p.component(), javax.swing.JButton.class, buttons);
        List<String> names = new ArrayList<>();
        for (javax.swing.JButton button : buttons) {
            names.add(button.getText());
        }
        assertTrue(names.toString(), names.containsAll(java.util.Arrays.asList("Reset", "Arrêt", "Appui maintenu")));
        assertTrue(names.toString(), !names.contains("Démarrage à froid")); // iLO 3 : absent du catalogue
    }

    @Test
    public void lo100PowerAccessOnlyEnablesSelectedActionsAndDoesNotCarryToNewPanel() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            Ctx ctx = new Ctx();
            ctx.generation = Generation.LO100;
            PowerPanel panel = new PowerPanel(ctx);
            JComponent view = panel.component();
            assertLo100EnabledActions(view, java.util.Collections.emptyList());

            List<javax.swing.JComboBox<?>> modes = new ArrayList<>();
            collect(view, javax.swing.JComboBox.class, modes);
            modes.get(0).setSelectedItem(PowerAccess.POWER_ON_ONLY);
            assertLo100EnabledActions(view, java.util.Collections.singletonList("Démarrer"));

            modes.get(0).setSelectedItem(PowerAccess.POWER_CONTROL);
            assertLo100EnabledActions(view, java.util.Arrays.asList("Démarrer", "Arrêt ACPI", "Coupure forcée"));
            assertLo100EnabledActions(new PowerPanel(ctx).component(), java.util.Collections.emptyList());

            modes.get(0).setSelectedItem(PowerAccess.READ_ONLY);
            assertLo100EnabledActions(view, java.util.Collections.emptyList());
        });
    }

    private static void assertLo100EnabledActions(JComponent view, List<String> expected) {
        List<javax.swing.JButton> buttons = new ArrayList<>();
        collect(view, javax.swing.JButton.class, buttons);
        List<String> enabled = new ArrayList<>();
        for (javax.swing.JButton button : buttons) {
            if (button.isEnabled() && button.getText() != null && !button.getText().isEmpty()) {
                enabled.add(button.getText());
            }
        }
        assertEquals(expected, enabled);
    }

    @Test
    public void logsFilterBySeverityAndSearch() {
        Ctx ctx = new Ctx();
        LogsPanel l = new LogsPanel(ctx);
        l.load();
        JTable t = table(l.component());
        assertEquals(2, t.getRowCount());
        assertEquals("31/12/2023 15:54", t.getValueAt(0, 0)); // le plus récent d'abord
        render(l.component());
        javax.swing.JComboBox<?> sev = findCombo(l.component(), 1);
        sev.setSelectedIndex(3); // Avertissement (Caution)
        assertEquals(1, t.getRowCount());
        assertEquals("POST Error: 1785", t.getValueAt(0, 4));
        sev.setSelectedIndex(0);
        javax.swing.JTextField q = findField(l.component());
        q.setText("power restored");
        assertEquals(1, t.getRowCount());
    }

    @Test
    public void networkBootAndMediaLoadReadOnly() {
        Ctx ctx = new Ctx();
        NetworkPanel n = new NetworkPanel(ctx);
        BootPanel b = new BootPanel(ctx);
        IloServer server = new IloServer();
        server.generation = ctx.generation();
        MediaPanel m = new MediaPanel(ctx, new ServerBackend(server));
        n.load();
        b.load();
        m.load();
        render(n.component());
        render(b.component());
        render(m.component());
        assertTrue(ctx.failures.toString(), ctx.failures.isEmpty());
        assertTrue(table(n.component()).getRowCount() >= 3);
        assertTrue(hasLabel(b.component(), "CD-ROM / DVD"));
        assertTrue(hasLabel(m.component(), "http://u:•••@nas/x.iso"));
        for (FakeSession fs : ctx.sessions) {
            for (String block : fs.sent) {
                assertTrue("lecture seule : " + block, !block.contains("MODE=\"write\""));
            }
        }
    }

    @Test
    public void lo100MediaUsesOnlyTheLocalIsoPanel() {
        Ctx ctx = new Ctx();
        ctx.generation = Generation.LO100;
        IloServer server = new IloServer();
        server.generation = ctx.generation();
        try (ServerBackend backend = new ServerBackend(server)) {
            MediaPanel panel = new MediaPanel(ctx, backend);
            panel.load();
            assertTrue(ctx.sessions.isEmpty());
            assertTrue(hasLabel(panel.component(), "le BMC doit pouvoir joindre ce poste"));
            assertTrue(hasLabel(panel.component(), "ISO locale en lecture seule"));
        }
    }

    @Test
    public void explorerListsCatalogReadsAndRenders() {
        Ctx ctx = new Ctx();
        ExplorerPanel e = new ExplorerPanel(ctx);
        render(e.component());
        javax.swing.JComboBox<?> examples = findCombo(e.component(), 0);
        assertTrue(examples.getItemCount() > 5);
        assertTrue(ctx.failures.isEmpty());
    }

    private static javax.swing.JComboBox<?> findCombo(Component c, int index) {
        List<javax.swing.JComboBox<?>> all = new ArrayList<>();
        collect(c, javax.swing.JComboBox.class, all);
        return all.get(index);
    }

    private static javax.swing.JTextField findField(Component c) {
        List<javax.swing.JTextField> all = new ArrayList<>();
        collect(c, javax.swing.JTextField.class, all);
        return all.get(0);
    }

    @SuppressWarnings("unchecked")
    private static <T> void collect(Component c, Class<?> type, List<T> out) {
        if (type.isInstance(c)) {
            out.add((T) c);
        }
        if (c instanceof Container) {
            for (Component k : ((Container) c).getComponents()) {
                collect(k, type, out);
            }
        }
    }
}
