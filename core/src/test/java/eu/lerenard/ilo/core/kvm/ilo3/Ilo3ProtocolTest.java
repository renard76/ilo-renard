package eu.lerenard.ilo.core.kvm.ilo3;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.Test;

public class Ilo3ProtocolTest {
    private static final String RC_INFO =
            "{\"enc_key\":\"000102030405060708090a0b0c0d0e0f\",\"enc_type\":0,\"rc_port\":17990,\"vm_key\":\"x\","
                    + "\"vm_port\":17988,\"protocol_version\":\"1.1\",\"optional_features\":\"ENCRYPT_KEY;ENCRYPT_VMKEY\","
                    + "\"server_name\":\"srv\",\"blade\":0,\"enclosure\":null,\"bay\":null}";

    @Test
    public void parsesRcInfo() throws Exception {
        Ilo3RcInfo rc = Ilo3RcInfo.parse(RC_INFO);
        assertEquals(17990, rc.rcPort);
        assertEquals(17988, rc.vmPort);
        assertEquals("1.1", rc.protocolVersion);
        assertTrue(rc.hasFeature("ENCRYPT_KEY"));
        assertTrue(rc.hasFeature("ENCRYPT_VMKEY"));
        assertEquals(16, rc.encKey.length);
        assertEquals(0x0f, rc.encKey[15]);
    }

    @Test
    public void helloIsMaskedWithEncKeyText() throws Exception {
        Ilo3RcInfo rc = Ilo3RcInfo.parse(RC_INFO);
        byte[] key = "abcdefghijklmnopqrstuvwxyz012345".getBytes(StandardCharsets.ISO_8859_1);
        byte[] h = Ilo3Console.hello(Ilo3Console.CMD_KVM, key, rc);
        assertEquals(34, h.length);
        // 0x2001 | 0x4000 (ENCRYPT_VMKEY) en petit-boutiste
        assertEquals(0x01, h[0] & 0xFF);
        assertEquals(0x60, h[1] & 0xFF);
        byte[] mask = rc.encKeyText.getBytes(StandardCharsets.ISO_8859_1);
        for (int i = 0; i < 32; i++) {
            assertEquals((byte) (key[i] ^ mask[i % mask.length]), h[2 + i]);
        }
    }

    @Test
    public void helloWithoutEncryptedKeyFeatureIsPlain() throws Exception {
        Ilo3RcInfo rc = Ilo3RcInfo.parse(RC_INFO.replace("ENCRYPT_KEY;ENCRYPT_VMKEY", ""));
        byte[] key = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.ISO_8859_1);
        byte[] h = Ilo3Console.hello(Ilo3Console.CMD_COMMAND, key, rc);
        assertEquals(0x02, h[0] & 0xFF);
        assertEquals(0x20, h[1] & 0xFF);
        assertArrayEquals(key, java.util.Arrays.copyOfRange(h, 2, 34));
    }

    @Test
    public void rc4MatchesJce() throws Exception {
        byte[] key = new byte[16];
        for (int i = 0; i < 16; i++) {
            key[i] = (byte) (i * 17 + 3);
        }
        Cipher c = Cipher.getInstance("ARCFOUR");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "ARCFOUR"));
        byte[] expect = c.doFinal(new byte[600]);
        Ilo3Crypto.Rc4 rc4 = new Ilo3Crypto.Rc4(key);
        for (int i = 0; i < expect.length; i++) {
            assertEquals("octet " + i, expect[i] & 0xFF, rc4.next());
        }
    }

    @Test
    public void aesOfbMatchesJceWithZeroIv() throws Exception {
        byte[] key = new byte[16];
        for (int i = 0; i < 16; i++) {
            key[i] = (byte) (255 - i * 7);
        }
        Cipher c = Cipher.getInstance("AES/OFB/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(new byte[16]));
        byte[] expect = c.doFinal(new byte[100]);
        Ilo3Crypto.AesOfb aes = new Ilo3Crypto.AesOfb(key);
        for (int i = 0; i < expect.length; i++) {
            assertEquals("octet " + i, expect[i] & 0xFF, aes.next());
        }
    }

    @Test
    public void hidKeysCoverUsAscii() {
        assertArrayEquals(new int[] {0x04, 0}, HidKeys.fromChar('a'));
        assertArrayEquals(new int[] {0x04, 1}, HidKeys.fromChar('A'));
        assertArrayEquals(new int[] {0x1E, 0}, HidKeys.fromChar('1'));
        assertArrayEquals(new int[] {0x1E, 1}, HidKeys.fromChar('!'));
        assertArrayEquals(new int[] {0x27, 0}, HidKeys.fromChar('0'));
        assertArrayEquals(new int[] {0x2C, 0}, HidKeys.fromChar(' '));
        assertArrayEquals(new int[] {0x38, 1}, HidKeys.fromChar('?'));
        assertArrayEquals(new int[] {0x35, 1}, HidKeys.fromChar('~'));
        assertArrayEquals(new int[] {0x34, 1}, HidKeys.fromChar('"'));
        assertNull(HidKeys.fromChar('é'));
    }

    @Test
    public void keyRecordMatchesAppletLayout() {
        // Ctrl gauche (0xE0) + Maj gauche (0xE1) + 'a' (0x04) : 01 00 mods 00 k1..k6
        assertArrayEquals(new byte[] {1, 0, 3, 0, 4, 0, 0, 0, 0, 0},
                Ilo3Console.keyRecord(java.util.Arrays.asList(0xE0, 0x04, 0xE1)));
        assertArrayEquals(new byte[] {1, 0, 0, 0, 0, 0, 0, 0, 0, 0}, Ilo3Console.keyRecord(java.util.Collections.<Integer>emptyList()));
        // sept touches : au plus six sont envoyées
        assertArrayEquals(new byte[] {1, 0, 0, 0, 4, 5, 6, 7, 8, 9},
                Ilo3Console.keyRecord(java.util.Arrays.asList(4, 5, 6, 7, 8, 9, 10)));
    }

    @Test
    public void typeTextPacesAndEmitsHidReportsInOrder() {
        RecordingTextOutput output = new RecordingTextOutput();
        List<Integer> waits = new ArrayList<>();
        Ilo3Console.sendText("aBé!", output, millis -> {
            waits.add(millis);
            return true;
        });

        assertEquals(10, waits.size());
        for (int milliseconds : waits) {
            assertEquals(55, milliseconds);
        }
        assertEquals(10, output.reports.size());
        assertReport(output, 0, 0x04);
        assertReport(output, 1);
        assertReport(output, 2, 0xE1);
        assertReport(output, 3, 0xE1, 0x05);
        assertReport(output, 4, 0xE1);
        assertReport(output, 5);
        assertReport(output, 6, 0xE1);
        assertReport(output, 7, 0xE1, 0x1E);
        assertReport(output, 8, 0xE1);
        assertReport(output, 9);
    }

    @Test
    public void typeTextInterruptionReleasesHeldModifiers() {
        RecordingTextOutput output = new RecordingTextOutput();
        int[] waits = {0};
        Ilo3Console.sendText("A", output, millis -> ++waits[0] < 2);

        assertEquals(2, waits[0]);
        assertEquals(3, output.reports.size());
        assertReport(output, 0, 0xE1);
        assertReport(output, 1, 0xE1, 0x04);
        assertReport(output, 2);
    }

    private static void assertReport(RecordingTextOutput output, int index, Integer... keys) {
        assertArrayEquals(Ilo3Console.keyRecord(Arrays.asList(keys)), output.reports.get(index));
    }

    private static final class RecordingTextOutput implements Ilo3Console.TextOutput {
        private final List<Integer> pressed = new ArrayList<>();
        private final List<byte[]> reports = new ArrayList<>();

        @Override
        public void keyDown(int hidUsage) {
            if (!pressed.contains(hidUsage)) {
                pressed.add(hidUsage);
                reports.add(Ilo3Console.keyRecord(pressed));
            }
        }

        @Override
        public void keyUp(int hidUsage) {
            if (pressed.remove(Integer.valueOf(hidUsage))) {
                reports.add(Ilo3Console.keyRecord(pressed));
            }
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public void releaseAllKeys() {
            if (!pressed.isEmpty()) {
                pressed.clear();
                reports.add(Ilo3Console.keyRecord(pressed));
            }
        }
    }

    @Test
    public void mouseRecordInvertsVerticalDeltaLikeApplet() {
        // dy écran positif (vers le bas) : l'applet envoie ancienY - nouveauY, donc un octet négatif (complément à deux)
        byte[] down = Ilo3Console.mouseRecord(1500, 750, 5, 7, 1);
        assertArrayEquals(new byte[] {2, 0, (byte) 0xDC, 0x05, (byte) 0xEE, 0x02, 5, (byte) -7, 1, 0}, down);
        byte[] up = Ilo3Console.mouseRecord(0, 0, -5, -7, 0);
        assertEquals(-5, up[6]);
        assertEquals(7, up[7]);
        // bornage à ±127
        byte[] big = Ilo3Console.mouseRecord(0, 0, 500, -500, 0);
        assertEquals(127, big[6]);
        assertEquals(127, big[7]);
        assertEquals(-127, Ilo3Console.mouseRecord(0, 0, -500, 500, 0)[6]);
        assertEquals(-127, Ilo3Console.mouseRecord(0, 0, -500, 500, 0)[7]);
    }
}
