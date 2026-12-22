/*
 * Comportement inspiré de Firstlight (Copyright 2026 Benjamin Dittmaier, Apache-2.0, https://github.com/ThatIsCraZy/Firstlight)
 * et vérifié contre l'applet Java de l'iLO 3. Voir THIRD_PARTY_NOTICES.md et docs/protocol-ilo3.md.
 */
package eu.lerenard.ilo.core.vmedia;

import eu.lerenard.ilo.core.i18n.Messages;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Lecteur de CD-ROM virtuel SCSI du tunnel de média virtuel (protocole v1 de l'iLO 3). L'iLO envoie des CDB de
 * 12 octets ; chaque réponse commence par un en-tête de 16 octets {@code de c0 ad 0b | drapeaux u32le | média |
 * clé | ASC | ASCQ | longueur u32le} suivi de la charge utile. Les champs SCSI des CDB sont gros-boutistes.
 *
 * <p>Comportement aligné sur l'applet Java de l'iLO 3 (classe {@code SCSIcdimage}) : l'état « média » passe de
 * 0 (absent) à 1 (changé, attention d'unité) puis 2 (prêt) à chaque requête ; le premier TEST UNIT READY, READ
 * ou READ CAPACITY répond donc « média changé » (clé 6, ASC 0x28) avant de devenir prêt.
 * Commandes : TEST UNIT READY, START STOP UNIT (éjection = fin de session), SEND DIAGNOSTIC (sans réponse),
 * PREVENT/ALLOW MEDIUM REMOVAL, READ CAPACITY(10), READ(10), READ(12), READ TOC, MODE SENSE(10), GET EVENT
 * STATUS NOTIFICATION ; le reste répond « commande invalide » (clé 5, ASC 0x24). Lecture seule : aucune commande
 * d'écriture n'est acceptée. Non thread-safe : un seul thread appelle {@link #process}.
 */
final class ScsiCdTarget {
    static final int SECTOR = 2048;
    private static final int MAX_CHUNK = 131072;
    static final int FLAG_KEEPALIVE = 2;
    static final int FLAG_DISCONNECT = 4;

    private final ImageSource image;
    private final OutputStream out;
    private int mediaState; // fdd_state : 0 absent, 1 changé, 2 prêt
    private int eventState;
    private int media;
    private long bytesRead;

    ScsiCdTarget(ImageSource image, OutputStream out) {
        this.image = image;
        this.out = out;
    }

    long bytesRead() {
        return bytesRead;
    }

    private static final int TRACE_MAX = 80;
    private final java.util.ArrayDeque<String> trace = new java.util.ArrayDeque<>();
    private final long startNanos = System.nanoTime();
    private long commandCount;

    private void record(byte[] req) {
        int op = req[0] & 0xFF;
        String detail = op == 0x28 || op == 0xa8
                ? "lba=" + be32(req, 2) + " blocs=" + (op == 0xa8 ? be32(req, 6) : be16(req, 7))
                : java.util.HexFormat.of().formatHex(req, 1, 10);
        String line = String.format("+%.1fs cmd=0x%02x %s", (System.nanoTime() - startNanos) / 1e9, op, detail);
        synchronized (trace) {
            commandCount++;
            if (trace.size() == TRACE_MAX) {
                trace.removeFirst();
            }
            trace.addLast(line);
        }
    }

    /** Dernières commandes SCSI reçues (pour comprendre une coupure), de la plus ancienne à la plus récente. */
    String diagnostics() {
        synchronized (trace) {
            return Messages.t("media.scsi.summary", String.valueOf(commandCount), String.valueOf(bytesRead)) + "\n"
                    + String.join("\n", trace);
        }
    }

    /** Traite un CDB ; renvoie faux après une éjection (fin du média). */
    boolean process(byte[] req) throws IOException {
        record(req);
        long size = image.length();
        if (size == 0) {
            media = 0;
            mediaState = 0;
            eventState = 4;
        } else {
            media = 1;
            if (mediaState < 2) {
                mediaState++;
            }
            if (eventState == 4) {
                eventState = 0;
            }
            if (eventState < 2) {
                eventState++;
            }
        }
        switch (req[0] & 0xFF) {
            case 0x1e:
                header(0, 0, 0, 0, 0);
                return true;
            case 0x25:
                readCapacity(size);
                return true;
            case 0x1d:
                return true;
            case 0x00:
                testUnitReady();
                return true;
            case 0x28:
            case 0xa8:
                read(req, size);
                return true;
            case 0x1b:
                header(0, 0, 0, 0, 0);
                if ((req[4] & 3) == 2) {
                    mediaState = 0;
                    eventState = 4;
                    return false;
                }
                return true;
            case 0x43:
                readToc(req, size);
                return true;
            case 0x5a:
                media = 1;
                reply(0, 0, 0, new byte[] {0, 8, 1, 0, 0, 0, 0, 0});
                return true;
            case 0x4a:
                eventStatus(req);
                return true;
            default:
                header(5, 0x24, 0, 0, 0);
                return true;
        }
    }

    /** En-tête de 16 octets (drapeaux 0), sans charge utile. */
    private void header(int sense, int asc, int ascq, int length, int flags) throws IOException {
        out.write(headerBytes(flags, media, sense, asc, ascq, length));
        out.flush();
    }

    static byte[] headerBytes(int flags, int media, int sense, int asc, int ascq, int length) {
        byte[] h = new byte[16];
        h[0] = (byte) 0xde;
        h[1] = (byte) 0xc0;
        h[2] = (byte) 0xad;
        h[3] = 0x0b;
        le32(h, 4, flags);
        h[8] = (byte) media;
        h[9] = (byte) sense;
        h[10] = (byte) asc;
        h[11] = (byte) ascq;
        le32(h, 12, length);
        return h;
    }

    private static void le32(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >> 8);
        b[off + 2] = (byte) (v >> 16);
        b[off + 3] = (byte) (v >> 24);
    }

    private void reply(int sense, int asc, int ascq, byte[] data) throws IOException {
        out.write(headerBytes(0, media, sense, asc, ascq, data.length));
        out.write(data);
        out.flush();
    }

    private void testUnitReady() throws IOException {
        if (mediaState == 0) {
            header(2, 0x3a, 0, 0, 0);
        } else if (mediaState == 1) {
            header(6, 0x28, 0, 0, 0);
            mediaState = 2;
        } else {
            header(0, 0, 0, 0, 0);
        }
    }

    private void readCapacity(long size) throws IOException {
        if (mediaState == 0) {
            header(2, 0x3a, 0, 0, 0);
        } else if (mediaState == 1) {
            header(6, 0x28, 0, 0, 0);
        } else {
            long last = size / SECTOR - 1;
            byte[] d = new byte[8];
            d[0] = (byte) (last >> 24);
            d[1] = (byte) (last >> 16);
            d[2] = (byte) (last >> 8);
            d[3] = (byte) last;
            d[6] = 8; // 0x00000800 = 2048
            reply(0, 0, 0, d);
        }
    }

    private void read(byte[] req, long size) throws IOException {
        long lba = be32(req, 2);
        long blocks = (req[0] & 0xFF) == 0xa8 ? be32(req, 6) : be16(req, 7);
        if (mediaState == 0) {
            header(2, 0x3a, 0, 0, 0);
            return;
        }
        if (mediaState == 1) {
            header(6, 0x28, 0, 0, 0);
            mediaState = 2;
            return;
        }
        long offset = lba * SECTOR;
        long length = blocks * SECTOR;
        if (length == 0) {
            header(0, 0, 0, 0, 0);
            return;
        }
        if (offset + length > size || length > Integer.MAX_VALUE) {
            header(5, 0x21, 0, 0, 0);
            return;
        }
        out.write(headerBytes(0, media, 0, 0, 0, (int) length));
        byte[] buf = new byte[(int) Math.min(MAX_CHUNK, length)];
        long done = 0;
        while (done < length) {
            int n = (int) Math.min(buf.length, length - done);
            readFully(offset + done, buf, n);
            out.write(buf, 0, n);
            done += n;
            bytesRead += n;
        }
        out.flush();
    }

    private void readFully(long pos, byte[] b, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int r = image.read(pos + off, b, off, len - off);
            if (r <= 0) {
                throw new IOException(Messages.t("media.scsi.read_failed", String.valueOf(pos + off)));
            }
            off += r;
        }
    }

    private void readToc(byte[] req, long size) throws IOException {
        boolean msf = (req[1] & 2) != 0;
        int format = (req[9] & 0xC0) >> 6;
        int alloc = (int) be16(req, 7);
        int blocks = (int) (size / SECTOR);
        double d = blocks / 75.0 + 2.0;
        int minutes = (int) d / 60;
        int seconds = (int) d % 60;
        int frames = (int) ((d - (int) d) * 75.0);
        byte[] b = new byte[Math.max(alloc, 20)];
        if (format == 0) {
            b[1] = 18;
            b[2] = 1;
            b[3] = 1;
            b[5] = 0x14;
            b[6] = 1;
            b[10] = (byte) (msf ? 2 : 0);
            b[13] = 0x14;
            b[14] = (byte) 0xaa;
            b[17] = msf ? (byte) minutes : (byte) (blocks >> 16);
            b[18] = msf ? (byte) seconds : (byte) (blocks >> 8);
            b[19] = msf ? (byte) frames : (byte) blocks;
        } else if (format == 1) {
            b[1] = 10;
            b[2] = 1;
            b[3] = 1;
            b[5] = 0x14;
            b[6] = 1;
            b[10] = (byte) (msf ? 2 : 0);
        }
        int n = Math.min(412, alloc);
        byte[] data = new byte[n];
        System.arraycopy(b, 0, data, 0, n);
        reply(0, 0, 0, data);
    }

    private void eventStatus(byte[] req) throws IOException {
        if ((req[1] & 1) == 0) {
            header(5, 0x24, 0, 0, 0);
            return;
        }
        int alloc = (int) be16(req, 7);
        if ((req[4] & 0x10) != 0) {
            byte[] d = {0, 6, 4, 16, 0, 0, 0, 0};
            if (eventState == 1) {
                d[4] = 4;
                d[5] = 2;
                if (alloc > 4) {
                    eventState = 2;
                }
            } else if (eventState == 4) {
                d[4] = 3;
                if (alloc > 4) {
                    eventState = 0;
                }
            } else {
                d[5] = 2;
            }
            reply(0, 0, 0, java.util.Arrays.copyOf(d, Math.min(alloc, 8)));
        } else {
            byte[] d = {0, 2, (byte) 0x80, 16};
            reply(0, 0, 0, java.util.Arrays.copyOf(d, Math.min(alloc, 4)));
        }
    }

    static long be32(byte[] b, int off) {
        return ((b[off] & 0xFFL) << 24) | ((b[off + 1] & 0xFF) << 16) | ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
    }

    static long be16(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }
}
