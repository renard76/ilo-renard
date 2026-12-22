package eu.lerenard.ilo.core.kvm.ilo3;

import java.security.GeneralSecurityException;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * Chiffrements de flux du canal KVM iLO 3 (protocole IRC v1). Le flux vidéo reçu et les enregistrements
 * clavier/souris envoyés sont masqués octet par octet avec le même schéma de clé : la clé est
 * {@code enc_key} de {@code /json/rc_info} (32 caractères hexadécimaux = 16 octets).
 *
 * <p>Le mode est choisi par le firmware dans le flux vidéo (commandes 12 et 13) : 0 aucun, 1 RC4, 2 AES-128
 * en mode OFB, 3 identique à 2 dans l'applet (clé de 16 octets seulement).
 */
final class Ilo3Crypto {
    static final int NONE = 0;
    static final int RC4 = 1;
    static final int AES128 = 2;
    static final int AES256 = 3;

    private Ilo3Crypto() {
    }

    /** Générateur d'octets de masque. */
    interface KeyStream {
        int next();
    }

    /** RC4 standard, clé de 16 octets, état conservé pendant toute la session. */
    static final class Rc4 implements KeyStream {
        private final int[] s = new int[256];
        private int i;
        private int j;

        Rc4(byte[] key16) {
            if (key16.length != 16) {
                throw new IllegalArgumentException("clé RC4 de 16 octets attendue");
            }
            for (int n = 0; n < 256; n++) {
                s[n] = n;
            }
            int k = 0;
            for (int n = 0; n < 256; n++) {
                k = (k + s[n] + (key16[n % 16] & 0xFF)) & 0xFF;
                int t = s[n];
                s[n] = s[k];
                s[k] = t;
            }
        }

        @Override
        public int next() {
            i = (i + 1) & 0xFF;
            j = (j + s[i]) & 0xFF;
            int t = s[i];
            s[i] = s[j];
            s[j] = t;
            return s[(s[i] + s[j]) & 0xFF];
        }
    }

    /** AES-128 en mode OFB à partir d'un vecteur d'initialisation nul. */
    static final class AesOfb implements KeyStream {
        private final Cipher cipher;
        private final byte[] block = new byte[16];
        private int pos;

        AesOfb(byte[] key16) {
            if (key16.length != 16) {
                throw new IllegalArgumentException("clé AES-128 de 16 octets attendue");
            }
            try {
                cipher = Cipher.getInstance("AES/ECB/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key16, "AES"));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
            // IV nul ; le premier masque est E(IV), calculé au premier appel de next()
            pos = 16;
        }

        @Override
        public int next() {
            if (pos == 16) {
                try {
                    cipher.update(block, 0, 16, block, 0);
                } catch (GeneralSecurityException e) {
                    throw new IllegalStateException(e);
                }
                pos = 0;
            }
            return block[pos++] & 0xFF;
        }
    }

    /**
     * Un flux de masque par sens (réception ou émission). Les états RC4/AES ne sont jamais réinitialisés
     * pendant la session : l'applet les crée une fois et ne consomme de masque que lorsque le chiffrement
     * est actif.
     */
    static final class Direction {
        private final byte[] key;
        private Rc4 rc4;
        private AesOfb aes;

        Direction(byte[] key16) {
            this.key = key16.clone();
        }

        int next(int mode) {
            switch (mode) {
                case RC4:
                    if (rc4 == null) {
                        rc4 = new Rc4(key);
                    }
                    return rc4.next();
                case AES128:
                case AES256:
                    if (aes == null) {
                        aes = new AesOfb(key);
                    }
                    return aes.next();
                default:
                    return 0;
            }
        }
    }
}
