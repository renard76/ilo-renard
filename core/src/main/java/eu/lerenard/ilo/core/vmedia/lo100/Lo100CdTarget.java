package eu.lerenard.ilo.core.vmedia.lo100;

import eu.lerenard.ilo.core.vmedia.ImageSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lecteur de CD-ROM SCSI (MMC) en lecture seule servi au BMC du LO100, d'après {@code ScsiIsoStorageTarget} de
 * {@code LIBM2-64.SO} : INQUIRY {@code SEngines / Remote Iso CDROM / 2.04}, secteurs de 2048 octets, listes de
 * fonctions et page de mode 0x2A de l'applet. Une instance par connexion (elle porte les données de sens) ; les
 * compteurs sont partagés. Aucune commande d'écriture n'est acceptée.
 *
 * <p>Écarts avec l'applet, tous voulus : READ CAPACITY renvoie le dernier LBA ({@code secteurs - 1}, l'applet
 * renvoie le nombre de secteurs), l'adresse du lead-out du TOC est donnée en MSF exact, READ(12) et START STOP UNIT
 * sont acceptés, un opcode inconnu répond ASC 0x20 (l'applet répond 0x24) et les CDB plus longs que le minimum de la
 * commande (le BMC en transmet de 12 octets pour GET CONFIGURATION) sont acceptés.
 */
final class Lo100CdTarget {
    static final int SECTOR = 2048;
    static final int GOOD = 0;
    static final int CHECK_CONDITION = 2;

    private static final int KEY_MEDIUM_ERROR = 3;
    private static final int KEY_ILLEGAL_REQUEST = 5;

    private static final byte[] VENDOR = "SEngines".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PRODUCT = "Remote Iso CDROM".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] VERSION = "2.04".getBytes(StandardCharsets.US_ASCII);

    /** Liste de fonctions de l'applet ({@code abyFeatureList}) : un descripteur par entrée. */
    private static final int[][] FEATURES = {
        {0x0000, 0x03, 0x00, 0x08, 0x01, 0x00},
        {0x0001, 0x03, 0x00, 0x00, 0x00, 0x01},
        {0x0002, 0x03, 0x00, 0x00, 0x00, 0x00},
        {0x0003, 0x03, 0x44, 0x00, 0x00, 0x00},
        {0x0010, 0x03, 0x00, 0x00, 0x08, 0x00, 0x00, 0x01, 0x00, 0x00},
        {0x001E, 0x03, 0x00, 0x00, 0x00, 0x00},
        {0x0100, 0x03},
        {0x0105, 0x03},
    };

    /** Page de mode 0x2A de l'applet ({@code abyModePage2A}). */
    private static final byte[] MODE_PAGE_2A = hex("2a18010030004600000000000000000000000000000000000000");

    /** Résultat d'une commande : état SCSI et données lues par l'hôte (déjà tronquées à la longueur demandée). */
    static final class Result {
        final int status;
        final byte[] data;

        Result(int status, byte[] data) {
            this.status = status;
            this.data = data;
        }
    }

    private final ImageSource image;
    private final long blocks;
    private final AtomicLong bytesRead;
    private int senseKey;
    private int asc;
    private int ascq;

    Lo100CdTarget(ImageSource image, AtomicLong bytesRead) {
        this.image = image;
        this.blocks = (image.length() + SECTOR - 1) / SECTOR;
        this.bytesRead = bytesRead;
    }

    long blocks() {
        return blocks;
    }

    /** Réinitialise l'état de sens (réinitialisation de bus demandée par le BMC). */
    void reset() {
        senseKey = 0;
        asc = 0;
        ascq = 0;
    }

    /**
     * Exécute un CDB.
     *
     * @param allocation longueur de données attendue par le BMC (octet 24 de l'en-tête de commande)
     */
    Result execute(byte[] cdb, int allocation) {
        if (cdb.length == 0) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        int op = cdb[0] & 0xFF;
        if (op == 0x03) {
            return requestSense(cdb, allocation);
        }
        // une commande autre que REQUEST SENSE efface le sens en attente
        senseKey = 0;
        asc = 0;
        ascq = 0;
        switch (op) {
            case 0x00:
            case 0x1E:
            case 0x1B:
                return good(null, allocation);
            case 0x12:
                return inquiry(cdb, allocation);
            case 0x25:
                return readCapacity(allocation);
            case 0x28:
                return cdb.length < 10 ? check(KEY_ILLEGAL_REQUEST, 0x24, 0)
                        : read(be32(cdb, 2), be16(cdb, 7), allocation);
            case 0xA8:
                return cdb.length < 12 ? check(KEY_ILLEGAL_REQUEST, 0x24, 0)
                        : read(be32(cdb, 2), be32(cdb, 6), allocation);
            case 0x43:
                return readToc(cdb, allocation);
            case 0x46:
                return getConfiguration(cdb, allocation);
            case 0x4A:
                return getEventStatus(cdb, allocation);
            case 0x51:
                return readDiscInformation(cdb, allocation);
            case 0x5A:
                return modeSense10(cdb, allocation);
            case 0x1A:
                return modeSense6(cdb, allocation);
            case 0x23:
                return readFormatCapacities(allocation);
            case 0xAC:
                return getPerformance(cdb, allocation);
            default:
                return check(KEY_ILLEGAL_REQUEST, 0x20, 0);
        }
    }

    private Result check(int key, int additional, int qualifier) {
        senseKey = key;
        asc = additional;
        ascq = qualifier;
        return new Result(CHECK_CONDITION, new byte[0]);
    }

    private static Result good(byte[] data, int allocation) {
        if (data == null || allocation <= 0) {
            return new Result(GOOD, new byte[0]);
        }
        return new Result(GOOD, data.length <= allocation ? data : Arrays.copyOf(data, allocation));
    }

    private Result requestSense(byte[] cdb, int allocation) {
        if (cdb.length >= 6 && (cdb[1] & 1) != 0) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        byte[] s = new byte[18];
        s[0] = 0x70;
        s[2] = (byte) (senseKey & 0x0F);
        s[7] = 0x0A;
        s[12] = (byte) asc;
        s[13] = (byte) ascq;
        senseKey = 0;
        asc = 0;
        ascq = 0;
        int n = cdb.length >= 5 ? Math.min(18, cdb[4] & 0xFF) : 18;
        return good(Arrays.copyOf(s, n), allocation);
    }

    private Result inquiry(byte[] cdb, int allocation) {
        if (cdb.length < 6) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        boolean evpd = (cdb[1] & 1) != 0;
        boolean cmddt = (cdb[1] & 2) != 0;
        int page = cdb[2] & 0xFF;
        int len = cdb[4] & 0xFF;
        if (cmddt) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        if (!evpd) {
            if (page != 0) {
                return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
            }
            byte[] d = new byte[36];
            d[0] = 0x05;
            d[3] = 0x32;
            d[4] = 0x1F;
            System.arraycopy(VENDOR, 0, d, 8, 8);
            System.arraycopy(PRODUCT, 0, d, 16, 16);
            System.arraycopy(VERSION, 0, d, 32, 4);
            return good(Arrays.copyOf(d, Math.min(36, len)), allocation);
        }
        byte[] d;
        switch (page) {
            case 0x00:
                d = new byte[] {0x05, 0x00, 0x00, 0x03, 0x00, (byte) 0x80, (byte) 0x83};
                break;
            case 0x80:
                d = new byte[] {0x05, (byte) 0x80, 0x00, 0x04, '1', '2', '3', '4'};
                break;
            case 0x83:
                d = new byte[] {0x05, (byte) 0x83, 0x00, 0x0C, 0x02, 0x00, 0x00, 0x08, 'S', 'E', 'n', 'g', 'i', 'n',
                    'e', 's'};
                break;
            default:
                return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        return good(Arrays.copyOf(d, Math.min(d.length, len)), allocation);
    }

    private Result readCapacity(int allocation) {
        byte[] d = new byte[8];
        putBe32(d, 0, (int) Math.max(0, Math.min(blocks - 1, 0xFFFFFFFFL)));
        putBe32(d, 4, SECTOR);
        return good(d, allocation);
    }

    private Result read(long lba, long count, int allocation) {
        if (count == 0) {
            return good(null, allocation);
        }
        if (lba + count > blocks || lba < 0) {
            return check(KEY_ILLEGAL_REQUEST, 0x21, 0);
        }
        long bytes = count * SECTOR;
        if (bytes > Lo100StorageProtocol.MAX_DATA_OUT) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        byte[] d = new byte[(int) bytes];
        long pos = lba * SECTOR;
        int off = 0;
        try {
            while (off < d.length) {
                int n = image.read(pos + off, d, off, d.length - off);
                if (n < 0) {
                    break; // fin d'image : le dernier secteur est complété par des zéros
                }
                off += n;
            }
        } catch (IOException e) {
            return check(KEY_MEDIUM_ERROR, 0x11, 0);
        }
        bytesRead.addAndGet(d.length);
        return new Result(GOOD, d);
    }

    private Result readToc(byte[] cdb, int allocation) {
        if (cdb.length < 10) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        boolean msf = (cdb[1] & 2) != 0;
        int format = cdb[2] & 0x0F;
        int track = cdb[6] & 0xFF;
        int len = be16(cdb, 7);
        byte[] d;
        if (format == 0 && track <= 1) {
            d = new byte[20];
            d[1] = 0x12;
            d[2] = 1;
            d[3] = 1;
            d[5] = 0x14;
            d[6] = 1;
            if (msf) {
                d[10] = 2; // LBA 0 = 00:02:00
            }
            d[13] = 0x14;
            d[14] = (byte) 0xAA;
            long lead = blocks;
            if (msf) {
                long f = lead + 150;
                d[17] = (byte) Math.min(f / (60 * 75), 255);
                d[18] = (byte) (f / 75 % 60);
                d[19] = (byte) (f % 75);
            } else {
                putBe32(d, 16, (int) lead);
            }
        } else if (format == 1 && track <= 1) {
            d = new byte[12];
            d[1] = 0x0A;
            d[2] = 1;
            d[3] = 1;
            d[5] = 0x14;
            d[6] = 1;
        } else {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        return good(Arrays.copyOf(d, Math.min(d.length, len)), allocation);
    }

    private Result getConfiguration(byte[] cdb, int allocation) {
        if (cdb.length < 10) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        int rt = cdb[1] & 3;
        int start = be16(cdb, 2);
        int len = be16(cdb, 7);
        byte[] out = new byte[8];
        out[7] = 0x08; // profil courant : CD-ROM
        int used = 8;
        for (int[] f : FEATURES) {
            if (rt == 2 ? f[0] != start : f[0] < start) {
                continue;
            }
            byte[] d = feature(f);
            out = Arrays.copyOf(out, used + d.length);
            System.arraycopy(d, 0, out, used, d.length);
            used += d.length;
            if (rt == 2) {
                break;
            }
        }
        putBe32(out, 0, used - 4);
        return good(Arrays.copyOf(out, Math.min(used, len)), allocation);
    }

    /** Descripteur de fonction : numéro, version/persistance/courant, longueur supplémentaire, données. */
    private static byte[] feature(int[] f) {
        byte[] d = new byte[4 + (f.length - 2)];
        d[0] = (byte) (f[0] >> 8);
        d[1] = (byte) f[0];
        d[2] = (byte) f[1];
        d[3] = (byte) (f.length - 2);
        for (int i = 2; i < f.length; i++) {
            d[2 + i] = (byte) f[i];
        }
        return d;
    }

    private Result getEventStatus(byte[] cdb, int allocation) {
        if (cdb.length < 10 || (cdb[1] & 1) == 0) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        int classes = cdb[4] & 0xFF;
        int len = be16(cdb, 7);
        byte[] d = new byte[8];
        if ((classes & 0x02) != 0) {
            event(d, 0x81, 0x80);
        } else if ((classes & 0x04) != 0) {
            event(d, 0x82, 0x00);
        } else if ((classes & 0x08) != 0) {
            event(d, 0x83, 0x80);
        } else if ((classes & 0x10) != 0) {
            event(d, 0x84, 0x02); // média présent, aucun changement
        } else if ((classes & 0x20) != 0) {
            event(d, 0x85, 0x80);
        } else if ((classes & 0x40) != 0) {
            event(d, 0x86, 0x00);
        } else {
            d[1] = 0;
            d[2] = (byte) 0x80; // aucune classe d'événement prise en charge
        }
        return good(Arrays.copyOf(d, Math.min(8, len)), allocation);
    }

    private static void event(byte[] d, int classByte, int detail) {
        d[1] = 0x04;
        d[2] = (byte) classByte;
        d[5] = (byte) detail;
    }

    private Result readDiscInformation(byte[] cdb, int allocation) {
        if (cdb.length < 10) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        byte[] d = new byte[34];
        d[1] = 0x20;
        d[2] = 0x0E;
        d[3] = 1;
        d[4] = 1;
        d[5] = 1;
        d[6] = 1;
        d[7] = 0x20;
        return good(Arrays.copyOf(d, Math.min(34, be16(cdb, 7))), allocation);
    }

    private Result modeSense10(byte[] cdb, int allocation) {
        if (cdb.length < 10) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        int page = cdb[2] & 0x3F;
        int len = be16(cdb, 7);
        if (page != 0x2A && page != 0x3F) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        byte[] d = new byte[8 + MODE_PAGE_2A.length];
        d[1] = 0x20;
        d[2] = 0x01;
        System.arraycopy(MODE_PAGE_2A, 0, d, 8, MODE_PAGE_2A.length);
        return good(Arrays.copyOf(d, Math.min(d.length, len)), allocation);
    }

    private Result modeSense6(byte[] cdb, int allocation) {
        if (cdb.length < 6) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        int page = cdb[2] & 0x3F;
        if (page != 0x2A && page != 0x3F) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        byte[] d = new byte[4 + MODE_PAGE_2A.length];
        d[0] = (byte) (d.length - 1);
        d[1] = 0x01;
        System.arraycopy(MODE_PAGE_2A, 0, d, 4, MODE_PAGE_2A.length);
        return good(Arrays.copyOf(d, Math.min(d.length, cdb[4] & 0xFF)), allocation);
    }

    private Result readFormatCapacities(int allocation) {
        byte[] d = new byte[12];
        d[3] = 8;
        putBe32(d, 4, (int) Math.min(blocks, 0xFFFFFFFFL));
        d[8] = 0x02; // média formaté
        d[9] = 0;
        d[10] = (byte) (SECTOR >> 8);
        d[11] = (byte) SECTOR;
        return good(d, allocation);
    }

    private Result getPerformance(byte[] cdb, int allocation) {
        if (cdb.length < 12) {
            return check(KEY_ILLEGAL_REQUEST, 0x24, 0);
        }
        byte[] d = new byte[24];
        if (be16(cdb, 8) != 0) {
            d[3] = 0x14;
            d[15] = 1;
            d[23] = 1;
        }
        return good(d, allocation);
    }

    static int be16(byte[] b, int o) {
        return (b[o] & 0xFF) << 8 | (b[o + 1] & 0xFF);
    }

    static long be32(byte[] b, int o) {
        return ((long) (b[o] & 0xFF) << 24) | (b[o + 1] & 0xFF) << 16 | (b[o + 2] & 0xFF) << 8 | (b[o + 3] & 0xFF);
    }

    private static void putBe32(byte[] b, int o, int v) {
        b[o] = (byte) (v >> 24);
        b[o + 1] = (byte) (v >> 16);
        b[o + 2] = (byte) (v >> 8);
        b[o + 3] = (byte) v;
    }

    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }
}
