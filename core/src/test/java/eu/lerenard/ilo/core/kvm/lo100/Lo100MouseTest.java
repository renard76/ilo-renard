package eu.lerenard.ilo.core.kvm.lo100;

import static org.junit.Assert.assertArrayEquals;

import java.io.ByteArrayOutputStream;
import org.junit.Test;

public class Lo100MouseTest {
    private final ByteArrayOutputStream wire = new ByteArrayOutputStream();
    private final Lo100Mouse mouse = new Lo100Mouse(wire::writeBytes);

    @Test
    public void controlUsesTheAppletsDefaultRelativeModeThenSynchronizesTheHostPointer() {
        mouse.beginControl();
        expect(0xB1, 0, 0xB2, 1, 0xC1, 0,
                0xB3, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0x80, 0x80, 0x80);
    }

    @Test
    public void movementsAreSignedPixelDeltasAndPositiveYMovesDown() {
        mouse.move(5, -3);
        mouse.move(0, 63);
        mouse.move(0, 0);
        expect(0xB5, 5, 0, 0, 0, 0xFD, 0xFF, 0xFF, 0xFF,
                0xB5, 0, 0, 0, 0, 0x3F, 0, 0, 0);
    }

    @Test
    public void buttonsAreRelativeStatesWithoutMovement() {
        mouse.button(1, true);
        mouse.button(2, true);
        mouse.button(1, true);
        mouse.button(1, false);
        mouse.releaseButtons();
        expect(0xB4, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0x81, 0x80, 0x80,
                0xB4, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0x81, 0x81, 0x80,
                0xB4, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0x80, 0x81, 0x80,
                0xB4, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0x80, 0x80, 0x80);
    }

    @Test
    public void aVideoModeChangeResynchronizesOnlyWhileTheSessionHasControl() {
        mouse.resize(800, 600, false);
        mouse.resize(800, 600, true);
        expect();
        mouse.resize(1024, 768, true);
        expect(0xB3, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0x80, 0x80, 0x80);
        mouse.resize(0, 0, true);
        expect();
    }

    private void expect(int... unsignedWireBytes) {
        byte[] expected = new byte[unsignedWireBytes.length];
        for (int i = 0; i < unsignedWireBytes.length; i++) {
            expected[i] = (byte) unsignedWireBytes[i];
        }
        assertArrayEquals(expected, wire.toByteArray());
        wire.reset();
    }
}
