package eu.lerenard.ilo.core.kvm.lo100;

import static org.junit.Assert.assertArrayEquals;

import java.io.ByteArrayOutputStream;
import org.junit.Test;

public class Lo100KeysTest {
    private static final class Reports {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final Lo100Keys keys = new Lo100Keys(bytes::writeBytes);

        void expect(int... transitions) {
            byte[] expected = new byte[transitions.length * 5];
            for (int i = 0; i < transitions.length; i++) {
                int p = i * 5;
                expected[p] = (byte) 209;
                expected[p + 1] = (byte) Math.abs(transitions[i]);
                expected[p + 3] = (byte) (transitions[i] > 0 ? 1 : 0);
            }
            assertArrayEquals(expected, bytes.toByteArray());
            bytes.reset();
        }
    }

    @Test
    public void usTextUsesShiftThreeForHashAndOneEnterForCrLf() {
        Reports r = new Reports();
        r.keys.typeText("#\r\nx");
        r.expect(0xE1, 0x20, -0x20, -0xE1, 0x28, -0x28, 0x1B, -0x1B);
    }

    @Test
    public void capsLockAndHeldModifiersDoNotChangeTypedTextOrLeaveKeysStuck() {
        Reports r = new Reports();
        r.keys.setCapsLock(true);
        r.keys.setKey(0xE0, true);
        r.keys.setKey(0xE5, true);
        r.keys.setKey(0xE5, true); // répétition d'un appui local
        r.keys.typeText("aB");
        r.expect(0xE0, 0xE5, -0xE0, -0xE5, 0xE1, 0x04, -0x04, -0xE1, 0x05, -0x05, 0xE0, 0xE5);
        r.keys.releaseAll();
        r.expect(-0xE0, -0xE5);
    }

    @Test
    public void ctrlAltDelDoesNotReleaseHeldControlOrDelete() {
        Reports r = new Reports();
        r.keys.setKey(0xE4, true);
        r.keys.setKey(0x4C, true);
        r.keys.ctrlAltDel();
        r.expect(0xE4, 0x4C, 0xE2, -0x4C, 0x4C, -0xE2);
        r.keys.setKey(0x4C, false);
        r.keys.releaseAll();
        r.expect(-0x4C, -0xE4);
    }
}
