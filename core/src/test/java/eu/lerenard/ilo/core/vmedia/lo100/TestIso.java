package eu.lerenard.ilo.core.vmedia.lo100;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Images ISO 9660 minimales pour les tests : descripteur de volume primaire (secteur 16), terminateur
 * (secteur 17), puis des secteurs dont chaque octet est déterminé par sa position. Utilisé aussi par le test en
 * direct (aucun fichier de l'utilisateur n'est jamais monté).
 */
public final class TestIso {
    public static final int SECTOR = 2048;
    public static final String VOLUME_ID = "ILO_RENARD_TEST";

    private TestIso() {
    }

    /** Octet de l'image à la position {@code i} (hors secteurs 16 et 17). */
    public static byte pattern(long i) {
        return (byte) (i * 31 + (i / SECTOR) * 7 + 5);
    }

    /** Contenu d'une image de {@code length} octets (au moins 18 secteurs). */
    public static byte[] build(int length) {
        if (length < 18 * SECTOR) {
            throw new IllegalArgumentException("au moins 18 secteurs");
        }
        byte[] b = new byte[length];
        for (int i = 0; i < length; i++) {
            b[i] = pattern(i);
        }
        int pvd = 16 * SECTOR;
        java.util.Arrays.fill(b, pvd, pvd + SECTOR, (byte) 0);
        b[pvd] = 1;
        System.arraycopy("CD001".getBytes(StandardCharsets.US_ASCII), 0, b, pvd + 1, 5);
        b[pvd + 6] = 1;
        byte[] id = new byte[32];
        java.util.Arrays.fill(id, (byte) ' ');
        byte[] v = VOLUME_ID.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(v, 0, id, 0, v.length);
        System.arraycopy(id, 0, b, pvd + 40, 32);
        int sectors = (length + SECTOR - 1) / SECTOR;
        bothEndian32(b, pvd + 80, sectors);
        bothEndian16(b, pvd + 128, SECTOR);
        int term = 17 * SECTOR;
        java.util.Arrays.fill(b, term, term + SECTOR, (byte) 0);
        b[term] = (byte) 255;
        System.arraycopy("CD001".getBytes(StandardCharsets.US_ASCII), 0, b, term + 1, 5);
        b[term + 6] = 1;
        return b;
    }

    public static Path write(Path file, int length) throws IOException {
        Files.write(file, build(length));
        return file;
    }

    private static void bothEndian32(byte[] b, int o, int v) {
        for (int i = 0; i < 4; i++) {
            b[o + i] = (byte) (v >> (8 * i));
            b[o + 7 - i] = (byte) (v >> (8 * i));
        }
    }

    private static void bothEndian16(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >> 8);
        b[o + 2] = (byte) (v >> 8);
        b[o + 3] = (byte) v;
    }
}
