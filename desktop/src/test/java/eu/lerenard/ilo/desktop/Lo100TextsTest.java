package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.lo100.SensorReading;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class Lo100TextsTest {
    private static SensorReading r(String name, String type, Double v, SensorReading.Status st, String problem,
            String... states) {
        return new SensorReading(name, type, v, v == null ? "" : "°C", false, st, Arrays.asList(states), problem);
    }

    @Test
    public void unavailabilityReasonsAreFrench() {
        assertTrue(Lo100Texts.problem("Sensor scanning is disabled").contains("balayage désactivé"));
        assertTrue(Lo100Texts.problem("The reading is not valid yet: the sensor is being re-armed or initialized")
                .contains("s'initialise"));
        assertTrue(Lo100Texts.problem("No reply from Satellite 20h through the BMC").contains("Satellite 20h"));
        assertTrue(Lo100Texts.problem("Get Sensor Reading failed: Insufficient privilege level").contains("privilèges"));
        assertTrue(Lo100Texts.problem("The sensor belongs to system software (owner ID 41h), not to a controller: "
                + "it has no reading").contains("logiciel"));
        assertTrue(Lo100Texts.problem("something unforeseen").contains("something unforeseen"));
        assertNull(Lo100Texts.problem(null));
    }

    @Test
    public void measuredSensorsComeBeforeUnmeasuredOnes() {
        List<SensorReading> all = Arrays.asList(
                r("Fan 1", "Fan", null, SensorReading.Status.UNAVAILABLE, "Sensor scanning is disabled"),
                r("Volt 3V", "Voltage", 3.3, SensorReading.Status.OK, null),
                r("Temp 2", "Temperature", 41.0, SensorReading.Status.OK, null),
                r("Temp 1", "Temperature", 38.0, SensorReading.Status.OK, null));
        List<SensorReading> measured = Lo100Texts.sorted(all, true);
        assertEquals(Arrays.asList("Temp 1", "Temp 2", "Volt 3V"),
                Arrays.asList(measured.get(0).name(), measured.get(1).name(), measured.get(2).name()));
        List<SensorReading> rest = Lo100Texts.sorted(all, false);
        assertEquals(1, rest.size());
        assertEquals("Fan 1", rest.get(0).name());
    }

    @Test
    public void detailUsesProblemThenTranslatedStates() {
        assertEquals("Présent, Redondance complète",
                Lo100Texts.detail(r("PS", "PowerSupply", null, SensorReading.Status.OK, null, "Device Present",
                        "Fully Redundant")));
        assertTrue(Lo100Texts.detail(r("x", "Fan", null, SensorReading.Status.UNAVAILABLE, "Sensor scanning is disabled"))
                .startsWith("Le contrôleur ne relève pas"));
    }

    @Test
    public void summaryCountsFaultsOnly() {
        assertTrue(Lo100Texts.summary(Collections.singletonList(r("a", "Fan", 1.0, SensorReading.Status.OK, null)))
                .contains("normaux"));
        assertEquals("1 capteur(s) hors limites ou en défaut.", Lo100Texts.summary(Arrays.asList(
                r("a", "Fan", 1.0, SensorReading.Status.CRITICAL, null),
                r("b", "Fan", null, SensorReading.Status.UNAVAILABLE, null))));
    }

    @Test
    public void detectionIsRedoneWhenHostChanges() {
        assertTrue(ServerDialog.needsProbe(null, null, "10.0.0.1"));
        assertFalse(ServerDialog.needsProbe(Generation.LO100, "10.0.0.1", "10.0.0.1"));
        assertTrue(ServerDialog.needsProbe(Generation.LO100, "10.0.0.1", "10.0.0.2"));
        assertTrue(ServerDialog.label(Generation.LO100).contains("sans certificat"));
        assertEquals("iLO 3", ServerDialog.label(Generation.ILO3));
    }

    @Test
    public void sensorsPanelRendersPowerThenMeasuredThenUnmeasured() throws Exception {
        java.awt.EventQueue.invokeAndWait(() -> {
            SensorsPanel p = new SensorsPanel();
            Snapshot snap = Snapshot.builder(null).power("OFF").sensors(Arrays.asList(
                    r("Fan 1", "Fan", null, SensorReading.Status.UNAVAILABLE, "Sensor scanning is disabled"),
                    r("Temp 1", "Temperature", 38.0, SensorReading.Status.OK, null))).build();
            p.onSnapshot(snap);
            assertTrue(p.component().getComponentCount() == 2);
            assertEquals("38 °C", SensorsPanel.value(r("Temp 1", "Temperature", 38.0, SensorReading.Status.OK, null)));
        });
    }
}
