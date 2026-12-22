package eu.lerenard.ilo.core.lo100;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.lo100.Lo100Status.PowerAccess;
import eu.lerenard.ilo.core.lo100.Lo100Status.PowerAction;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import org.metricshub.ipmi.client.IpmiCompletionCodeException;
import org.metricshub.ipmi.client.SyntheticSensors;
import org.metricshub.ipmi.core.coding.commands.sdr.SensorState;
import org.metricshub.ipmi.core.coding.commands.sel.GetSelEntryResponseData;
import org.metricshub.ipmi.core.coding.commands.sel.SelRecord;
import org.metricshub.ipmi.core.coding.payload.CompletionCode;
import org.metricshub.ipmi.core.coding.payload.lan.IPMIException;

/** Analyse des capteurs et du SEL à partir d'octets synthétiques : aucun accès réseau. */
public class Lo100StatusTest {
    @Test
    public void powerWritesAreRejectedBeforeOpeningAnyIpmiSession() {
        for (PowerAction action : PowerAction.values()) {
            assertTrue(assertThrows(IloException.class,
                    () -> Lo100Status.controlPower(null, PowerAccess.READ_ONLY, action))
                    .getMessage().contains("pas autorisée"));
        }
        assertTrue(PowerAccess.POWER_ON_ONLY.allows(PowerAction.POWER_UP));
        for (PowerAction action : List.of(PowerAction.SOFT_SHUTDOWN, PowerAction.POWER_DOWN)) {
            assertTrue(assertThrows(IloException.class,
                    () -> Lo100Status.controlPower(null, PowerAccess.POWER_ON_ONLY, action))
                    .getMessage().contains("pas autorisée"));
        }
        IloServer ilo3 = new IloServer();
        ilo3.generation = Generation.ILO3;
        assertTrue(assertThrows(IloException.class,
                () -> Lo100Status.controlPower(ilo3, PowerAccess.POWER_CONTROL, PowerAction.SOFT_SHUTDOWN))
                .getMessage().contains("profil LO100"));
    }

    @Test
    public void acpiAndForcedShutdownUseDifferentChassisControlBytes() {
        assertEquals(5, PowerAction.SOFT_SHUTDOWN.command.getCode());
        assertEquals(0, PowerAction.POWER_DOWN.command.getCode());
        assertEquals(1, PowerAction.POWER_UP.command.getCode());
    }

    // 1 700 000 000 s = 2023-11-14T22:13:20 sur l'horloge brute du BMC (little-endian : 00 F1 53 65)
    private static final byte[] TS_2023 = {0x00, (byte) 0xF1, 0x53, 0x65};
    private static final byte[] TS_PRE_INIT = {0x05, 0x00, 0x00, 0x00};
    private static final byte[] TS_UNSPECIFIED = {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF};

    private static byte[] system(int id, byte[] ts, int sensorType, int sensorNumber, int dirAndType, int offset) {
        byte[] r = new byte[16];
        r[0] = (byte) id;
        r[1] = (byte) (id >> 8);
        r[2] = 0x02;
        System.arraycopy(ts, 0, r, 3, 4);
        r[7] = 0x20;
        r[9] = 0x04;
        r[10] = (byte) sensorType;
        r[11] = (byte) sensorNumber;
        r[12] = (byte) dirAndType;
        r[13] = (byte) offset;
        return r;
    }

    private static GetSelEntryResponseData reply(byte[] record, int next) {
        GetSelEntryResponseData d = new GetSelEntryResponseData();
        d.setSelRecord(SelRecord.populateSelRecord(record));
        d.setNextRecordId(next);
        return d;
    }

    // ---- événements ----------------------------------------------------------------------------------

    @Test
    public void systemEventKeepsBmcClockWithoutZone() {
        // température (01h), capteur 0x31, seuil (01h) franchi vers le haut (assertion), décalage 9
        Event e = Lo100Status.toEvent(SelRecord.populateSelRecord(system(7, TS_2023, 0x01, 0x31, 0x01, 0x09)));
        assertEquals(7, e.id());
        assertEquals(LocalDateTime.of(2023, 11, 14, 22, 13, 20), e.timestamp());
        assertTrue(e.description(), e.description().startsWith("Temperature, capteur 49 : "));
        assertTrue(e.description(), e.description().contains("Upper Critical Going High"));
        assertTrue(e.description(), e.description().endsWith("(déclenché)"));
    }

    @Test
    public void deassertionIsReported() {
        Event e = Lo100Status.toEvent(SelRecord.populateSelRecord(system(8, TS_2023, 0x01, 0x31, 0x81, 0x09)));
        assertTrue(e.description(), e.description().endsWith("(retiré)"));
    }

    @Test
    public void preInitAndUnspecifiedTimestampsGiveNoDate() {
        Event pre = Lo100Status.toEvent(SelRecord.populateSelRecord(system(1, TS_PRE_INIT, 0x04, 0x10, 0x01, 0x00)));
        assertNull(pre.timestamp());
        assertTrue(pre.description(), pre.description().startsWith("[horloge du BMC non réglée, 5 s"));
        Event unspecified = Lo100Status.toEvent(
                SelRecord.populateSelRecord(system(2, TS_UNSPECIFIED, 0x04, 0x10, 0x01, 0x00)));
        assertNull(unspecified.timestamp());
        assertFalse(unspecified.description().startsWith("["));
    }

    @Test
    public void oemRecordsAreDescribedWithTheirBytes() {
        byte[] r = new byte[16];
        r[0] = 3;
        r[2] = (byte) 0xC0; // OEM horodaté
        System.arraycopy(TS_2023, 0, r, 3, 4);
        for (int i = 10; i < 16; i++) {
            r[i] = (byte) (0xA0 + i);
        }
        Event e = Lo100Status.toEvent(SelRecord.populateSelRecord(r));
        assertEquals(LocalDateTime.of(2023, 11, 14, 22, 13, 20), e.timestamp());
        assertEquals("Enregistrement OEM AA AB AC AD AE AF", e.description());

        byte[] n = new byte[16];
        n[0] = 4;
        n[2] = (byte) 0xE0; // OEM non horodaté
        n[3] = 0x01;
        Event e2 = Lo100Status.toEvent(SelRecord.populateSelRecord(n));
        assertNull(e2.timestamp());
        assertTrue(e2.description().startsWith("Enregistrement OEM 01 00"));
    }

    // ---- parcours du SEL -----------------------------------------------------------------------------

    private static final class FakeSel implements Lo100Status.SelSource {
        final Map<Integer, GetSelEntryResponseData> entries = new HashMap<>();
        int count;
        int requests;

        @Override
        public int entryCount() {
            return count;
        }

        @Override
        public GetSelEntryResponseData entry(int recordId) {
            requests++;
            GetSelEntryResponseData d = entries.get(recordId);
            if (d == null) {
                throw new IpmiCompletionCodeException("Get SEL Entry",
                        new IPMIException(CompletionCode.DataNotPresent));
            }
            return d;
        }
    }

    @Test
    public void walkFollowsNextRecordIdsFromTheFirstEntry() throws IOException {
        FakeSel sel = new FakeSel();
        sel.count = 3;
        sel.entries.put(0, reply(system(0x10, TS_2023, 0x01, 1, 0x01, 0), 0x11));
        sel.entries.put(0x11, reply(system(0x11, TS_2023, 0x01, 2, 0x01, 0), 0x12));
        sel.entries.put(0x12, reply(system(0x12, TS_2023, 0x01, 3, 0x01, 0), 0xFFFF));
        List<Event> out = Lo100Status.walk(sel);
        assertEquals(3, out.size());
        assertEquals(0x10, out.get(0).id());
        assertEquals(0x11, out.get(1).id());
        assertEquals(0x12, out.get(2).id());
        assertEquals(3, sel.requests);
    }

    @Test
    public void emptyLogSendsNoGetEntry() throws IOException {
        FakeSel sel = new FakeSel();
        assertTrue(Lo100Status.walk(sel).isEmpty());
        assertEquals(0, sel.requests);
    }

    @Test
    public void walkRefusesLoopsAndWrongRecords() {
        FakeSel loop = new FakeSel();
        loop.count = 2;
        loop.entries.put(0, reply(system(5, TS_2023, 1, 1, 1, 0), 6));
        loop.entries.put(6, reply(system(6, TS_2023, 1, 1, 1, 0), 5));
        loop.entries.put(5, loop.entries.get(0));
        try {
            Lo100Status.walk(loop);
            fail();
        } catch (IloException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("boucle"));
        } catch (IOException e) {
            fail(e.toString());
        }

        FakeSel wrong = new FakeSel();
        wrong.count = 2;
        wrong.entries.put(0, reply(system(5, TS_2023, 1, 1, 1, 0), 6));
        wrong.entries.put(6, reply(system(9, TS_2023, 1, 1, 1, 0), 0xFFFF));
        try {
            Lo100Status.walk(wrong);
            fail();
        } catch (IloException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("0009h"));
        } catch (IOException e) {
            fail(e.toString());
        }
    }

    @Test
    public void entryErasedMidWalkKeepsWhatWasRead() throws IOException {
        FakeSel sel = new FakeSel();
        sel.count = 2;
        sel.entries.put(0, reply(system(5, TS_2023, 1, 1, 1, 0), 6)); // l'enregistrement 6 a disparu
        List<Event> out = Lo100Status.walk(sel);
        assertEquals(1, out.size());
    }

    // ---- capteurs ------------------------------------------------------------------------------------

    @Test
    public void analogTemperatureIsConverted() {
        SensorReading r = Lo100Status.from(
                SyntheticSensors.analog("Temp 1", 0x01, 0x01, false, 37, SensorState.Ok, true));
        assertEquals("Temp 1", r.name());
        assertEquals("Temperature", r.type());
        assertEquals(37.0, r.value(), 0.0001);
        assertEquals("°C", r.unit());
        assertFalse(r.percentage());
        assertEquals(SensorReading.Status.OK, r.status());
        assertNull(r.problem());
    }

    @Test
    public void thresholdCrossingMapsToStatus() {
        SensorReading r = Lo100Status.from(
                SyntheticSensors.analog("Fan 1", 0x04, 0x12, false, 200, SensorState.AboveUpperCritical, true));
        assertEquals("Fan", r.type());
        assertEquals("RPM", r.unit());
        assertEquals(SensorReading.Status.CRITICAL, r.status());
        assertEquals(200.0, r.value(), 0.0001);
        SensorReading nc = Lo100Status.from(
                SyntheticSensors.analog("Volt", 0x02, 0x04, false, 12, SensorState.BelowLowerNonCritical, true));
        assertEquals("V", nc.unit());
        assertEquals(SensorReading.Status.NON_CRITICAL, nc.status());
        SensorReading nr = Lo100Status.from(
                SyntheticSensors.analog("Volt", 0x02, 0x04, false, 12, SensorState.AboveUpperNonRecoverable, true));
        assertEquals(SensorReading.Status.NON_RECOVERABLE, nr.status());
    }

    @Test
    public void percentageSensorUsesPercentSign() {
        SensorReading r = Lo100Status.from(
                SyntheticSensors.analog("Fan 2", 0x04, 0x00, true, 55, SensorState.Ok, true));
        assertTrue(r.percentage());
        assertEquals("%", r.unit());
    }

    @Test
    public void unavailableSensorHasNoValueButAProblem() {
        SensorReading r = Lo100Status.from(
                SyntheticSensors.analog("Temp 2", 0x01, 0x01, false, 0, SensorState.Invalid, false));
        assertNull(r.value());
        assertEquals(SensorReading.Status.UNAVAILABLE, r.status());
        assertNotNull(r.problem());
    }

    // ---- paramètres ----------------------------------------------------------------------------------

    @Test
    public void missingCredentialsAreRefusedBeforeAnyPacket() {
        IloServer s = new IloServer();
        s.host = "192.0.2.1";
        s.user = "u";
        s.password = "";
        try {
            Lo100Status.powerOn(s);
            fail();
        } catch (IloException expected) {
            assertTrue(expected.getMessage().contains("mot de passe"));
        } catch (IOException e) {
            fail(e.toString());
        }
    }

    @Test
    public void onlyAnEncryptedCipherSuiteIsUsed() {
        // 3 = RAKP-HMAC-SHA1 / HMAC-SHA1-96 / AES-CBC-128 ; jamais 0, 1, 2, 6, 7, 11, 15, 16 (sans chiffrement)
        assertEquals(3, Lo100Status.CIPHER_SUITE);
    }
}
