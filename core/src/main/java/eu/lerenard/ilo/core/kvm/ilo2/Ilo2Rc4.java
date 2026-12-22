/*
 * Portage Java du chiffrement RC4 de l'applet console HP iLO 2 (classes com.hp.ilo2.remcons.RC4 et
 * VMD5 de rc175p11.jar, firmware 2.33), recoupé avec ILO2Remastered (ilo2/crypto.py).
 *
 * MIT License - Copyright (c) 2026 Davide Patrone (voir THIRD_PARTY_NOTICES.md)
 */
package eu.lerenard.ilo.core.kvm.ilo2;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Flux RC4 de la console iLO 2. Ce n'est pas du RC4 « graine = clé » : la clé effective est
 * {@code MD5(graine || clé précédente)} (16 zéros au départ), réutilisée cycliquement par le
 * calendrier de clé RC4 standard. {@link #updateKey()} refait la dérivation et réinitialise le
 * flux : le firmware le demande aux deux sens à la fois (commande DVC 9).
 */
final class Ilo2Rc4 {
    private final byte[] pre = new byte[16];
    private final byte[] key = new byte[16];
    private final int[] sBox = new int[256];
    private int i;
    private int j;

    /** @param seed 16 octets (INFOB pour le sens serveur→client, INFOC pour client→serveur). */
    Ilo2Rc4(byte[] seed) {
        if (seed.length != 16) {
            throw new IllegalArgumentException("la graine RC4 fait 16 octets");
        }
        System.arraycopy(seed, 0, pre, 0, 16);
        updateKey();
    }

    void updateKey() {
        MessageDigest md5;
        try {
            md5 = MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        md5.update(pre);
        md5.update(key);
        System.arraycopy(md5.digest(), 0, key, 0, 16);
        for (int n = 0; n < 256; n++) {
            sBox[n] = n;
        }
        int jj = 0;
        for (int n = 0; n < 256; n++) {
            jj = (jj + sBox[n] + (key[n % 16] & 0xFF)) & 0xFF;
            int t = sBox[n];
            sBox[n] = sBox[jj];
            sBox[jj] = t;
        }
        i = 0;
        j = 0;
    }

    /** Octet suivant du flux de clé. */
    int next() {
        i = (i + 1) & 0xFF;
        j = (j + sBox[i]) & 0xFF;
        int t = sBox[i];
        sBox[i] = sBox[j];
        sBox[j] = t;
        return sBox[(sBox[i] + sBox[j]) & 0xFF];
    }

    /** XOR en place avec le flux de clé. */
    void xor(byte[] buf, int off, int len) {
        for (int k = off; k < off + len; k++) {
            buf[k] = (byte) (buf[k] ^ next());
        }
    }
}
