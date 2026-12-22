package eu.lerenard.ilo.core.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.model.HealthReport.Status;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import org.junit.Test;

/** Réponses réelles enregistrées serveurs allumés (ML350 G6 / iLO 2, ML110 G7 / iLO 3). */
public class HealthReportTest {

    @Test
    public void ilo2FansTemperaturesSuppliesAndBackplaneDrives() throws Exception {
        HealthReport h = HealthReport.parse(Fixtures.load("ilo2", "get_embedded_health"));

        assertEquals(4, h.fans().size());
        for (HealthReport.Fan f : h.fans()) {
            assertEquals("System", f.zone());
            assertEquals(Status.OK, f.status());
            assertEquals(Integer.valueOf(21), f.speed());
            assertEquals("Percentage", f.unit());
        }
        assertEquals("Fan 4", h.fans().get(3).label());

        assertEquals(24, h.temperatures().size());
        HealthReport.Temperature ambient = h.temperatures().get(0);
        assertEquals("Temp 1", ambient.label());
        assertEquals("Ambient", ambient.location());
        assertEquals(Integer.valueOf(18), ambient.current());
        assertEquals(Integer.valueOf(42), ambient.caution());
        assertEquals(Integer.valueOf(46), ambient.critical());
        assertEquals("Celsius", ambient.unit());
        HealthReport.Temperature system = h.temperatures().get(21);
        assertEquals("System", system.location());
        assertEquals(Integer.valueOf(54), system.current());
        assertEquals(Integer.valueOf(110), system.caution());
        assertEquals(Integer.valueOf(115), system.critical());
        // La sonde la plus chaude est « Temp 22 » (54 °C).
        assertEquals("Temp 22", h.hottest().label());

        assertEquals(2, h.powerSupplies().size());
        assertEquals(Status.OK, h.powerSupplies().get(0).status());
        // Seule la première alimentation est branchée : la seconde est signalée en panne.
        assertEquals(Status.FAILED, h.powerSupplies().get(1).status());
        assertEquals("Failed", h.powerSupplies().get(1).statusText());

        // L'iLO 2 ne renvoie ni processeurs, ni mémoire, ni NIC, ni firmware.
        assertTrue(h.processors().isEmpty());
        assertTrue(h.memory().isEmpty());
        assertTrue(h.nics().isEmpty());
        assertTrue(h.firmware().isEmpty());
        assertTrue(h.vrms().isEmpty());
        assertTrue(h.powerSummary().isEmpty());

        // Deux fonds de panier (adresses 224 et 226), quatre baies chacun, six disques présents.
        assertEquals(8, h.storage().size());
        HealthReport.Component bay1 = h.storage().get(0);
        assertEquals("Baie 1", bay1.label());
        assertEquals(Status.OK, bay1.status());
        assertEquals("224", bay1.property("ENCLOSURE_ADDR"));
        assertEquals("1.16", bay1.property("BACKPLANE_FIRMWARE"));
        assertEquals("DF146A4941", bay1.property("PRODUCT_ID"));
        assertEquals("Off", bay1.property("UID_LED"));
        HealthReport.Component bay5 = h.storage().get(4);
        assertEquals("226", bay5.property("ENCLOSURE_ADDR"));
        assertEquals("ST1000DM010-2EP", bay5.property("PRODUCT_ID"));
        HealthReport.Component bay7 = h.storage().get(6);
        assertEquals(Status.ABSENT, bay7.status());
        assertEquals("N/A", bay7.property("PRODUCT_ID"));

        assertEquals("Ok", h.glance().get("FANS"));
        assertEquals("Fully Redundant", h.glance().get("FANS_REDUNDANCY"));
        assertEquals("Not Redundant", h.glance().get("POWER_SUPPLIES_REDUNDANCY"));
        assertEquals("Ok", h.glance().get("DRIVE"));
        assertEquals(Status.OK, h.overall());
    }

    @Test
    public void ilo3FansTemperaturesProcessorsMemoryNicsAndFirmware() throws Exception {
        HealthReport h = HealthReport.parse(Fixtures.load("ilo3", "get_embedded_health"));

        assertEquals(3, h.fans().size());
        assertEquals("Fan 1", h.fans().get(0).label());
        assertEquals(Integer.valueOf(31), h.fans().get(0).speed());
        assertEquals("Fan 8", h.fans().get(2).label());
        assertEquals(Integer.valueOf(10), h.fans().get(2).speed());
        assertEquals(Status.OK, h.fans().get(0).status());

        assertEquals(12, h.temperatures().size());
        HealthReport.Temperature inlet = h.temperatures().get(0);
        assertEquals("01-Inlet Ambient", inlet.label());
        assertEquals("Ambient", inlet.location());
        assertEquals(Integer.valueOf(21), inlet.current());
        assertEquals(Integer.valueOf(42), inlet.caution());
        assertEquals(Integer.valueOf(46), inlet.critical());
        assertEquals("06-HD Max", h.hottest().label());
        assertEquals(Integer.valueOf(50), h.hottest().current());

        assertEquals(1, h.powerSupplies().size());
        assertEquals(Status.OK, h.powerSupplies().get(0).status());
        assertEquals("0 Watts", h.powerSummary().get("PRESENT_POWER_READING"));
        assertEquals("Balanced", h.powerSummary().get("HIGH_EFFICIENCY_MODE"));
        assertEquals(1, h.vrms().size());
        assertEquals("VRM 1", h.vrms().get(0).label());
        assertEquals(Status.OK, h.vrms().get(0).status());

        assertEquals(1, h.processors().size());
        HealthReport.Component cpu = h.processors().get(0);
        assertEquals("Proc 1", cpu.label());
        assertEquals("3200 MHz", cpu.property("SPEED"));
        assertEquals("4/4 cores; 8 threads", cpu.property("EXECUTION_TECHNOLOGY"));
        assertEquals("8192 KB", cpu.property("INTERNAL_L3_CACHE"));

        assertEquals(4, h.memory().size());
        assertEquals("DIMM  1", h.memory().get(0).label());
        assertEquals("4096 MB", h.memory().get(0).property("MEMORY_SIZE"));
        assertEquals("1333 MHz", h.memory().get(0).property("MEMORY_SPEED"));
        assertEquals("1600 MHz", h.memory().get(1).property("MEMORY_SPEED"));

        assertEquals(3, h.nics().size());
        assertEquals("Port 1", h.nics().get(0).label());
        assertEquals("iLO Dedicated Network Port", h.nics().get(2).label());

        assertEquals(6, h.firmware().size());
        assertEquals("HP ProLiant System ROM", h.firmware().get(0).label());
        assertEquals("04/04/2019", h.firmware().get(0).property("FIRMWARE_VERSION"));
        assertEquals("iLO", h.firmware().get(3).label());
        assertEquals("1.94 Pass 2 Dec 06 2020", h.firmware().get(3).property("FIRMWARE_VERSION"));

        assertTrue(h.storage().isEmpty());
        assertEquals("OK", h.glance().get("FANS"));
        assertEquals(Status.OK, h.overall());
    }

    @Test
    public void statusClassification() {
        assertEquals(Status.OK, Status.of("Ok"));
        assertEquals(Status.OK, Status.of("OK"));
        assertEquals(Status.OK, Status.of("Good, In Use"));
        assertEquals(Status.ABSENT, Status.of("Not Installed"));
        assertEquals(Status.ABSENT, Status.of("Not Present"));
        assertEquals(Status.ABSENT, Status.of("Not Present/Not Installed"));
        assertEquals(Status.FAILED, Status.of("Failed"));
        assertEquals(Status.WARNING, Status.of("Degraded"));
        assertEquals(Status.UNKNOWN, Status.of("Other"));
        assertEquals(Status.UNKNOWN, Status.of(null));
    }

    @Test
    public void unavailableReadingsStayNull() throws Exception {
        String xml = "<RIBCL VERSION=\"2.22\"><RESPONSE STATUS=\"0x0000\" MESSAGE=\"No error\"/>"
                + "<GET_EMBEDDED_HEALTH_DATA><TEMPERATURE><TEMP><LABEL VALUE=\"x\"/><LOCATION VALUE=\"CPU\"/>"
                + "<STATUS VALUE=\"Not Installed\"/><CURRENTREADING VALUE=\"N/A\"/><CAUTION VALUE=\"N/A\"/>"
                + "<CRITICAL VALUE=\"N/A\"/></TEMP></TEMPERATURE></GET_EMBEDDED_HEALTH_DATA></RIBCL>";
        HealthReport h = HealthReport.parse(RibclResult.parse(xml));
        HealthReport.Temperature t = h.temperatures().get(0);
        assertNull(t.current());
        assertNull(t.caution());
        assertNull(t.critical());
        assertEquals(Status.ABSENT, t.status());
        assertEquals(Status.UNKNOWN, h.overall());
        assertNull(h.hottest());
    }

    @Test
    public void guideMemoryDetailsFormatIsSupported() throws Exception {
        String xml = "<RIBCL VERSION=\"2.22\"><RESPONSE STATUS=\"0x0000\" MESSAGE=\"No error\"/>"
                + "<GET_EMBEDDED_HEALTH_DATA><MEMORY><MEMORY_DETAILS_SUMMARY><CPU_1><NUMBER_OF_SOCKETS VALUE=\"6\"/></CPU_1>"
                + "</MEMORY_DETAILS_SUMMARY><MEMORY_DETAILS><CPU_1><SOCKET VALUE=\"1\"/><STATUS VALUE=\"Good, In Use\"/>"
                + "<SIZE VALUE=\"2048 MB\"/></CPU_1><CPU_1><SOCKET VALUE=\"2\"/><STATUS VALUE=\"Not Present\"/></CPU_1>"
                + "</MEMORY_DETAILS></MEMORY></GET_EMBEDDED_HEALTH_DATA></RIBCL>";
        HealthReport h = HealthReport.parse(RibclResult.parse(xml));
        assertEquals(2, h.memory().size());
        assertEquals("1", h.memory().get(0).label());
        assertEquals(Status.OK, h.memory().get(0).status());
        assertEquals("2048 MB", h.memory().get(0).property("SIZE"));
        assertEquals(Status.ABSENT, h.memory().get(1).status());
    }

    @Test
    public void errorStatusFailsTheParse() throws Exception {
        try {
            HealthReport.parse(Fixtures.load("ilo3", "get_power_readings"));
            org.junit.Assert.fail();
        } catch (CommandFailedException e) {
            assertTrue(e.isUnsupported());
        }
    }
}
