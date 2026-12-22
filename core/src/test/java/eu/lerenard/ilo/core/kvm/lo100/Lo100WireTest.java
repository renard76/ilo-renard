package eu.lerenard.ilo.core.kvm.lo100;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class Lo100WireTest {
    /**
     * L'applet écrit un octet nul après la commande de chaque message sans charge utile ({@code writeBuffer} de
     * {@code RequestPrimaryControl}, {@code RequestKeyIndicators}, {@code RelinquishFullControl},
     * {@code RequestVesaMode}). Sans lui, le BMC avale l'octet de commande suivant et le flux se désynchronise :
     * la souris passe encore, mais les touches du clavier se perdent.
     */
    @Test
    public void payloadFreeMessagesCarryTheAppletPaddingByte() {
        assertArrayEquals(new byte[] {(byte) 0xD3, 0}, Lo100Wire.requestPrimaryControl());
        assertArrayEquals(new byte[] {(byte) 0xC1, 0}, Lo100Wire.requestKeyIndicators());
        assertArrayEquals(new byte[] {(byte) 0xF1, 0}, Lo100Wire.requestVesaMode());
        assertArrayEquals(new byte[] {(byte) Lo100Wire.CMD_RELINQUISH_FULL_CONTROL, 0}, Lo100Wire.relinquishFullControl());
    }
}
