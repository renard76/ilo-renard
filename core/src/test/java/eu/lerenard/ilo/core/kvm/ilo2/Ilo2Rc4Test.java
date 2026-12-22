package eu.lerenard.ilo.core.kvm.ilo2;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Vecteurs produits par ILO2Remastered (ilo2/crypto.py) pour la graine 00 01 … 0f. */
public class Ilo2Rc4Test {
    private static String keystream(Ilo2Rc4 rc4, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(String.format("%02x", rc4.next()));
        }
        return sb.toString();
    }

    @Test
    public void keystreamAndKeyRotationMatchReference() {
        byte[] seed = new byte[16];
        for (int i = 0; i < 16; i++) {
            seed[i] = (byte) i;
        }
        Ilo2Rc4 rc4 = new Ilo2Rc4(seed);
        assertEquals("90452175d2bddba800851a6af17cc0751737adb9ed059a7bbd3975b126a7159c", keystream(rc4, 32));
        rc4.updateKey();
        assertEquals("0593afdf9fd26eff19f3b7bb15d41a4ecd67b1a284d8bb952915403f7cc872fd", keystream(rc4, 32));
        rc4.updateKey();
        assertEquals("bcac9198ba5bd7c5d9d6b3e62ac5d111", keystream(rc4, 16));
    }

    @Test
    public void xorIsItsOwnInverse() {
        byte[] seed = new byte[16];
        seed[3] = 9;
        byte[] data = "\u001b[7\u001b[9 test".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        byte[] copy = data.clone();
        new Ilo2Rc4(seed).xor(copy, 0, copy.length);
        new Ilo2Rc4(seed).xor(copy, 0, copy.length);
        org.junit.Assert.assertArrayEquals(data, copy);
    }
}
