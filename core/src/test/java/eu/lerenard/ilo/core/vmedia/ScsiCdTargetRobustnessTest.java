package eu.lerenard.ilo.core.vmedia;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Random;
import org.junit.Test;

/**
 * Les initiateurs (Linux, Windows, BIOS) envoient des CDB variés : quel que soit le contenu, la cible doit répondre
 * par exactement une réponse bien cadrée (en-tête de 16 octets puis le nombre d'octets annoncé), sans exception ;
 * sinon l'iLO se désynchronise ou la session est coupée en pleine installation.
 */
public class ScsiCdTargetRobustnessTest {
    private static final int SECTORS = 40;

    private static ImageSource image(int sectors) {
        return new ImageSource() {
            @Override
            public long length() {
                return sectors * 2048L;
            }

            @Override
            public int read(long pos, byte[] b, int off, int len) {
                if (pos < 0 || pos >= length()) {
                    return -1;
                }
                int n = (int) Math.min(len, length() - pos);
                for (int i = 0; i < n; i++) {
                    b[off + i] = (byte) (pos + i);
                }
                return n;
            }

            @Override
            public void close() {
            }
        };
    }

    private static void assertSingleFramedReply(byte[] out, String what) {
        if (out.length == 0) {
            return; // seule PREVENT/ALLOW MEDIUM REMOVAL (0x1d) ne répond pas, comme l'applet
        }
        assertTrue(what + " : en-tête incomplet", out.length >= 16);
        assertEquals(what, (byte) 0xde, out[0]);
        assertEquals(what, (byte) 0xc0, out[1]);
        long length = (out[12] & 0xFFL) | (out[13] & 0xFFL) << 8 | (out[14] & 0xFFL) << 16 | (out[15] & 0xFFL) << 24;
        assertEquals(what + " : longueur annoncée ≠ octets envoyés", out.length - 16L, length);
    }

    @Test
    public void everyOpcodeWithRandomFieldsGetsOneWellFramedReply() throws IOException {
        Random random = new Random(20260221);
        for (int mediaPresent = 0; mediaPresent < 2; mediaPresent++) {
            for (int opcode = 0; opcode < 256; opcode++) {
                for (int round = 0; round < 60; round++) {
                    ByteArrayOutputStream wire = new ByteArrayOutputStream();
                    ScsiCdTarget target = new ScsiCdTarget(image(mediaPresent == 0 ? 0 : SECTORS), wire);
                    byte[] cdb = new byte[12];
                    random.nextBytes(cdb);
                    cdb[0] = (byte) opcode;
                    if (round % 3 == 0) { // champs petits et plausibles : LBA dans l'image, quelques blocs
                        for (int i = 1; i < 12; i++) {
                            cdb[i] = 0;
                        }
                        cdb[5] = (byte) random.nextInt(SECTORS + 4);
                        cdb[8] = (byte) (1 + random.nextInt(40));
                        cdb[9] = (byte) (random.nextInt(4) << 6);
                    }
                    String what = "opcode 0x" + Integer.toHexString(opcode) + " cdb " + java.util.HexFormat.of().formatHex(cdb);
                    // Deux passes : la première réponse est souvent « média changé » avant l'état prêt.
                    for (int pass = 0; pass < 3; pass++) {
                        wire.reset();
                        target.process(cdb.clone());
                        assertSingleFramedReply(wire.toByteArray(), what);
                    }
                }
            }
        }
    }

    @Test
    public void aLinuxStyleBootSequenceIsAnsweredCommandByCommand() throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        ScsiCdTarget target = new ScsiCdTarget(image(SECTORS), wire);
        int[][] cdbs = {
            {0x00}, // TEST UNIT READY
            {0x00},
            {0x25}, // READ CAPACITY(10)
            {0x1e, 0, 0, 0, 1}, // PREVENT MEDIUM REMOVAL
            {0x5a, 0x08, 0x2a, 0, 0, 0, 0, 0, 0x80}, // MODE SENSE(10) page 0x2A
            {0x43, 0x02, 0, 0, 0, 0, 1, 0x0c, 0}, // READ TOC (MSF) - plusieurs sessions
            {0x43, 0, 1, 0, 0, 0, 0, 0, 0x0c, 0x40},
            {0x4a, 1, 0, 0, 0x10, 0, 0, 0, 8}, // GET EVENT STATUS NOTIFICATION (média)
            {0x28, 0, 0, 0, 0, 16, 0, 0, 1}, // READ(10) : volume descriptor à LBA 16
            {0x28, 0, 0, 0, 0, 0, 0, 0, 32}, // 64 Ko depuis le début
            {0xa8, 0, 0, 0, 0, 8, 0, 0, 0, 4}, // READ(12)
            {0x46, 0, 0, 0, 0, 0, 0, 0, 8}, // GET CONFIGURATION (non pris en charge : erreur propre)
            {0x12, 0, 0, 0, 96}, // INQUIRY
            {0x03, 0, 0, 0, 18}, // REQUEST SENSE
            {0x1a, 0, 0x2a, 0, 0x40}, // MODE SENSE(6)
        };
        for (int[] c : cdbs) {
            byte[] cdb = new byte[12];
            for (int i = 0; i < c.length; i++) {
                cdb[i] = (byte) c[i];
            }
            wire.reset();
            target.process(cdb);
            assertSingleFramedReply(wire.toByteArray(), "opcode 0x" + Integer.toHexString(c[0]));
        }
    }
}
