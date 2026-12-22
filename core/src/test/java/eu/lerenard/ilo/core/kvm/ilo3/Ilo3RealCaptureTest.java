package eu.lerenard.ilo.core.kvm.ilo3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.zip.CRC32;
import org.junit.Test;

/**
 * Rejoue de vrais octets vidéo capturés sur un iLO 3 (ProLiant ML110 G7, firmware 1.94) pendant le démarrage
 * d'un hôte : flux déchiffré, de l'en-tête firmware (RC4, 5 bits par couleur, demi-hauteur annoncée) jusqu'au
 * premier écran complet en 1024×768 (console texte). Le décodeur Go indépendant de Firstlight produit la même
 * image (CRC identique) ; l'image a aussi été contrôlée visuellement.
 */
public class Ilo3RealCaptureTest {
    @Test
    public void realIlo3StreamDecodesToFullScreen() throws Exception {
        byte[] stream;
        try (InputStream in = getClass().getResourceAsStream("/ilo3/real-capture-ilo3-1024x768.bin")) {
            assertNotNull(in);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                b.write(buf, 0, n);
            }
            stream = b.toByteArray();
        }
        final int[][] fb = new int[1][];
        final int[] dim = new int[2];
        final int[] header = new int[4];
        final int[] blocks = new int[1];
        Ilo3VideoDecoder d = new Ilo3VideoDecoder(new Ilo3VideoDecoder.Events() {
            @Override
            public void onResize(int w, int h) {
                dim[0] = w;
                dim[1] = h;
                fb[0] = new int[w * h];
            }

            @Override
            public void onNoVideo() {
            }

            @Override
            public void onBlock(int x, int y, int w, int h, int[] p) {
                blocks[0]++;
                for (int r = 0; r < h; r++) {
                    System.arraycopy(p, r * w, fb[0], (y + r) * dim[0] + x, w);
                }
            }

            @Override
            public void onClear() {
            }

            @Override
            public void onAckRequested() {
            }

            @Override
            public void onRefreshRequested() {
            }

            @Override
            public void onCipher(int mode) {
            }

            @Override
            public void onHeader(int bpc, int cipher, int license, int flags) {
                header[0] = bpc;
                header[1] = cipher;
                header[2] = license;
                header[3] = flags;
            }

            @Override
            public void onPower(boolean on) {
            }

            @Override
            public void onFrameRate(int fps) {
            }

            @Override
            public void onPrint(int channel, String text) {
            }

            @Override
            public void onSeize() {
            }

            @Override
            public void onExit() {
            }
        }, null);
        d.feed(stream, 0, stream.length);

        assertEquals(5, header[0]);
        assertEquals(1, header[1]);
        assertEquals(1024, dim[0]);
        assertEquals(768, dim[1]);
        assertEquals(3168, blocks[0]);
        CRC32 crc = new CRC32();
        int lit = 0;
        for (int p : fb[0]) {
            crc.update(p >>> 24);
            crc.update(p >>> 16);
            crc.update(p >>> 8);
            crc.update(p);
            if ((p & 0xFFFFFF) != 0) {
                lit++;
            }
        }
        assertEquals(2903, lit);
        assertEquals(0xdb811f31L, crc.getValue());
    }
}
