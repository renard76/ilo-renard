package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.lo100.Event;
import eu.lerenard.ilo.core.lo100.SensorReading;
import eu.lerenard.ilo.core.model.PowerReadings;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class PanelsLogicTest {
    // ---- explorateur : toute écriture doit être détectée --------------------------------------------

    @Test
    public void explorerDetectsWritesByModeAndByCommandName() {
        assertTrue(ExplorerPanel.isMutating("<SERVER_INFO MODE=\"write\"><SET_HOST_POWER HOST_POWER=\"No\"/></SERVER_INFO>"));
        assertTrue(ExplorerPanel.isMutating("<SERVER_INFO MODE='WRITE'><X/></SERVER_INFO>"));
        // une écriture déguisée en lecture reste détectée par le nom de la commande
        assertTrue(ExplorerPanel.isMutating("<SERVER_INFO MODE=\"read\"><PRESS_PWR_BTN/></SERVER_INFO>"));
        assertTrue(ExplorerPanel.isMutating("<RIB_INFO MODE=\"read\"><RESET_RIB/></RIB_INFO>"));
        assertTrue(ExplorerPanel.isMutating("<SERVER_INFO MODE=\"read\"><SERVER_AUTO_PWR VALUE=\"Yes\"/></SERVER_INFO>"));
        assertTrue(ExplorerPanel.isMutating("<RIB_INFO MODE=\"read\"><INSERT_VIRTUAL_MEDIA DEVICE=\"CDROM\"/></RIB_INFO>"));
        assertFalse(ExplorerPanel.isMutating("<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>"));
        assertFalse(ExplorerPanel.isMutating("<RIB_INFO MODE=\"read\"><GET_EVENT_LOG/></RIB_INFO>"));
    }

    @Test
    public void explorerStripsAnEnvelopeSoProfileCredentialsAreUsed() {
        String typed = "<?xml version=\"1.0\"?><RIBCL VERSION=\"2.0\"><LOGIN USER_LOGIN=\"a\" PASSWORD=\"b\">"
                + "<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO></LOGIN></RIBCL>";
        String stripped = ExplorerPanel.stripEnvelope(typed);
        assertEquals("<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>", stripped);
        assertFalse(stripped.contains("PASSWORD"));
    }

    @Test
    public void explorerRendersStatusesAndData() throws Exception {
        RibclResult r = RibclResult.parse(FakeSession.ok("<GET_HOST_POWER HOST_POWER=\"OFF\"/>"));
        String text = ExplorerPanel.render(r);
        assertTrue(text, text.contains("0x0000"));
        assertTrue(text, text.contains("HOST_POWER=\"OFF\""));
        String err = ExplorerPanel.render(RibclResult.parse(FakeSession.UNSUPPORTED));
        assertTrue(err, err.contains("0x003C") && err.contains("non pris en charge"));
    }

    // ---- actions d'alimentation : issues du catalogue, générations respectées ------------------------

    @Test
    public void powerActionsBuildCatalogWriteBlocks() {
        for (PowerActions.Action a : PowerActions.all()) {
            String block = a.block();
            assertTrue(block, block.startsWith("<SERVER_INFO MODE=\"write\">"));
            assertTrue(block, block.contains(a.command));
        }
        PowerActions.Action off = null;
        for (PowerActions.Action a : PowerActions.all()) {
            if (a.label.equals("Arrêt")) {
                off = a;
            }
        }
        assertEquals("<SERVER_INFO MODE=\"write\"><SET_HOST_POWER HOST_POWER=\"No\"/></SERVER_INFO>", off.block());
    }

    @Test
    public void powerActionsFollowTheGeneration() {
        List<String> ilo3 = new ArrayList<>();
        for (PowerActions.Action a : PowerActions.forGeneration(Generation.ILO3)) {
            ilo3.add(a.command);
        }
        List<String> ilo2 = new ArrayList<>();
        for (PowerActions.Action a : PowerActions.forGeneration(Generation.ILO2)) {
            ilo2.add(a.command);
        }
        assertTrue(ilo2.contains("COLD_BOOT_SERVER"));
        assertFalse(ilo3.contains("COLD_BOOT_SERVER"));
        assertTrue(ilo3.containsAll(Arrays.asList("PRESS_PWR_BTN", "HOLD_PWR_BTN", "RESET_SERVER", "SET_HOST_POWER")));
        assertTrue(PowerActions.forGeneration(Generation.LO100).isEmpty());
    }

    @Test
    public void confirmationsNameTheServerAndTheAction() {
        assertTrue(ConfirmDialog.firstMessage("Atelier", "Reset").contains("Atelier"));
        assertTrue(ConfirmDialog.firstMessage("Atelier", "Reset").contains("Reset"));
        assertTrue(ConfirmDialog.secondMessage("Atelier", "Reset").contains("Atelier"));
        assertTrue(ConfirmDialog.secondMessage("Atelier", "Reset").contains("Reset"));
    }

    // ---- consommation ------------------------------------------------------------------------------

    private static PowerReadings readings(String present, String avg) throws Exception {
        String inner = "<GET_POWER_READINGS><PRESENT_POWER_READING VALUE=\"" + present + "\" UNIT=\"Watts\"/>"
                + "<AVERAGE_POWER_READING VALUE=\"" + avg + "\" UNIT=\"Watts\"/></GET_POWER_READINGS>";
        return PowerReadings.parse(RibclResult.parse(FakeSession.ok(inner)));
    }

    @Test
    public void wattsPreferInstantThenHealthThenAverage() throws Exception {
        assertEquals(Integer.valueOf(120), Watts.pick(readings("120", "100"), null, false).value);
        Watts avg = Watts.pick(readings("0", "164"), null, false);
        assertEquals(Integer.valueOf(164), avg.value);
        assertTrue(avg.average);
        assertNull("0 W instantané sur un serveur allumé = pas de mesure", Watts.pick(readings("0", "0"), null, false).value);
        assertEquals(Integer.valueOf(0), Watts.pick(null, null, true).value);
    }

    // ---- LO100 : points d'intégration ---------------------------------------------------------------

    private static SensorReading sensor(String name, double v, String unit) {
        return new SensorReading(name, "Other", v, unit, false, SensorReading.Status.OK, Collections.emptyList(), null);
    }

    @Test
    public void lo100WattsOnlyWhenUnambiguous() {
        assertEquals(Integer.valueOf(212), Lo100SnapshotSource.totalWatts(Arrays.asList(sensor("Temp 1", 30, "°C"), sensor("Power", 211.6, "W"))));
        assertEquals(Integer.valueOf(300), Lo100SnapshotSource.totalWatts(Arrays.asList(
                sensor("PSU1", 150, "W"), sensor("PSU2", 150, "W"), sensor("Total Power", 300, "W"))));
        assertNull(Lo100SnapshotSource.totalWatts(Arrays.asList(sensor("PSU1", 150, "W"), sensor("PSU2", 150, "W"))));
        assertNull(Lo100SnapshotSource.totalWatts(Collections.singletonList(sensor("Temp", 30, "°C"))));
        assertEquals(Integer.valueOf(0), Lo100SnapshotSource.totalWatts(
                Collections.singletonList(sensor("Power", 0, "W"))));
        assertEquals(Integer.valueOf(0), Lo100SnapshotSource.totalWatts(Arrays.asList(
                sensor("PSU1", 150, "W"), sensor("Total Power", 0, "W"))));
        assertNull(Lo100SnapshotSource.totalWatts(Arrays.asList(sensor("PSU1", 150, "W"), sensor("PSU2", 0, "W"))));
    }

    @Test
    public void lo100EventsAreShownNewestFirst() {
        List<Event> events = Arrays.asList(
                new Event(1, LocalDateTime.of(2024, 1, 2, 3, 4), "premier"),
                new Event(2, null, "second"));
        List<LogsPanel.Row> rows = LogsPanel.fromEvents(events);
        assertEquals("second", rows.get(0).text);
        assertEquals("—", rows.get(0).when);
        assertEquals("02/01/2024 03:04", rows.get(1).when);
        assertEquals("SEL #1", rows.get(1).source);
    }

    @Test
    public void snapshotSourceExistsOnlyForSupportedGenerations() {
        assertTrue(SnapshotSource.forGeneration(Generation.ILO2, null) instanceof RibclSnapshotSource);
        assertTrue(SnapshotSource.forGeneration(Generation.ILO3, null) instanceof RibclSnapshotSource);
        assertTrue(SnapshotSource.forGeneration(Generation.LO100, null) instanceof Lo100SnapshotSource);
        assertEquals(60, SnapshotSource.forGeneration(Generation.LO100, null).refreshSeconds());
    }

    // ---- divers ------------------------------------------------------------------------------------

    @Test
    public void chartAxisIsRoundedAboveTheMaximum() {
        assertEquals(20, WattChart.axisMax(0));
        assertEquals(200, WattChart.axisMax(101));
        assertEquals(100, WattChart.axisMax(100));
        assertEquals(400, WattChart.axisMax(331));
    }

    @Test
    public void canvasFitsWithoutDistortion() {
        assertEquals(0.5, ConsoleCanvas.fit(512, 600, 1024, 768), 1e-9);
        assertEquals(1.0, ConsoleCanvas.fit(1024, 768, 1024, 768), 1e-9);
        assertEquals(1.0, ConsoleCanvas.fit(100, 100, 0, 0), 1e-9);
    }

    @Test
    public void mediaUrlPasswordIsMasked() {
        assertEquals("http://u:•••@host/x.iso", MediaPanel.hidePassword("http://u:secret@host/x.iso"));
        assertEquals("http://host/x.iso", MediaPanel.hidePassword("http://host/x.iso"));
    }

    @Test
    public void helpIsSafeAndStopsStartup() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertTrue(DesktopApp.handleOptions(new String[] {"--help"}, new PrintStream(out), new PrintStream(err)));
        assertTrue(out.toString().contains("--help"));
        assertEquals(0, err.size());
        assertFalse(DesktopApp.handleOptions(new String[0], new PrintStream(out), new PrintStream(err)));
        assertTrue(DesktopApp.handleOptions(new String[] {"--bogus"}, new PrintStream(out), new PrintStream(err)));
        assertTrue(err.toString().contains("--bogus"));
    }

    @Test
    public void fingerprintsAreFormattedWithColons() {
        assertEquals("AB:12:0F", Fingerprints.format("ab120f"));
        assertEquals("AB:12", Fingerprints.format("ab:12"));
    }

    @Test
    public void certificateAndAuthFailuresAreRecognisedThroughCauses() {
        Exception mismatch = new java.io.IOException("x",
                new eu.lerenard.ilo.core.tls.CertificatePin.CertificateMismatchException("aa", "bb"));
        assertEquals("bb", Errors.mismatch(mismatch).observed);
        assertTrue(Errors.isAuthFailure(new eu.lerenard.ilo.core.model.CommandFailedException("0x005F", "Login failed")));
        assertFalse(Errors.isAuthFailure(new java.io.IOException("Connection reset")));
    }
}
