package eu.lerenard.ilo.core.vmedia;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.kvm.ilo3.Ilo3RcInfo;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

/** Faux iLO : rejoue des CDB SCSI et vérifie les réponses octet pour octet. */
public class VirtualCdTest {
    private static final String RC_INFO =
            "{\"enc_key\":\"000102030405060708090a0b0c0d0e0f\",\"rc_port\":17990,\"vm_port\":17988,"
                    + "\"protocol_version\":\"1.1\",\"optional_features\":\"ENCRYPT_KEY;ENCRYPT_VMKEY\"}";

    /** Image synthétique : octet i = (i * 31 + i / 2048) modulo 256. */
    static final class PatternImage implements ImageSource {
        private final long length;
        boolean closed;

        PatternImage(int sectors) {
            this.length = (long) sectors * 2048;
        }

        static byte at(long i) {
            return (byte) (i * 31 + i / 2048);
        }

        @Override
        public long length() {
            return length;
        }

        @Override
        public int read(long pos, byte[] b, int off, int len) {
            if (pos >= length) {
                return -1;
            }
            int n = (int) Math.min(len, length - pos);
            // lectures courtes volontaires : 1000 octets au plus
            n = Math.min(n, 1000);
            for (int i = 0; i < n; i++) {
                b[off + i] = at(pos + i);
            }
            return n;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static byte[] header(int flags, int media, int sense, int asc, int ascq, int len) {
        return ScsiCdTarget.headerBytes(flags, media, sense, asc, ascq, len);
    }

    private static byte[] cat(byte[]... parts) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            b.write(p, 0, p.length);
        }
        return b.toByteArray();
    }

    private static byte[] cdb(int... v) {
        byte[] b = new byte[12];
        for (int i = 0; i < v.length; i++) {
            b[i] = (byte) v[i];
        }
        return b;
    }

    private static byte[] expectedPattern(long from, int len) {
        byte[] d = new byte[len];
        for (int i = 0; i < len; i++) {
            d[i] = PatternImage.at(from + i);
        }
        return d;
    }

    private static byte[] run(ScsiCdTarget t, ByteArrayOutputStream sink, byte[] req) throws IOException {
        sink.reset();
        t.process(req);
        return sink.toByteArray();
    }

    @Test
    public void scsiRepliesAreByteExact() throws Exception {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        PatternImage img = new PatternImage(10);
        ScsiCdTarget t = new ScsiCdTarget(img, sink);

        // 1re requête : attention d'unité « média changé » (clé 6, ASC 0x28)
        assertArrayEquals(header(0, 1, 6, 0x28, 0, 0), run(t, sink, cdb(0x00)));
        // 2e : prêt
        assertArrayEquals(header(0, 1, 0, 0, 0, 0), run(t, sink, cdb(0x00)));
        // READ CAPACITY : dernier LBA 9, blocs de 2048 octets
        assertArrayEquals(
                cat(header(0, 1, 0, 0, 0, 8), new byte[] {0, 0, 0, 9, 0, 0, 8, 0}), run(t, sink, cdb(0x25)));
        // READ(10) LBA 2, 2 blocs
        assertArrayEquals(
                cat(header(0, 1, 0, 0, 0, 4096), expectedPattern(4096, 4096)),
                run(t, sink, cdb(0x28, 0, 0, 0, 0, 2, 0, 0, 2, 0)));
        // READ(12) LBA 9, 1 bloc : dernier secteur
        assertArrayEquals(
                cat(header(0, 1, 0, 0, 0, 2048), expectedPattern(9 * 2048L, 2048)),
                run(t, sink, cdb(0xa8, 0, 0, 0, 0, 9, 0, 0, 0, 1, 0, 0)));
        // READ(12) LBA 9, 2 blocs : hors limites (clé 5, ASC 0x21)
        assertArrayEquals(
                header(0, 1, 5, 0x21, 0, 0), run(t, sink, cdb(0xa8, 0, 0, 0, 0, 9, 0, 0, 0, 2, 0, 0)));
        // READ(10) de 0 bloc : succès sans données
        assertArrayEquals(header(0, 1, 0, 0, 0, 0), run(t, sink, cdb(0x28, 0, 0, 0, 0, 1, 0, 0, 0, 0)));
        // MODE SENSE(10)
        assertArrayEquals(
                cat(header(0, 1, 0, 0, 0, 8), new byte[] {0, 8, 1, 0, 0, 0, 0, 0}), run(t, sink, cdb(0x5a)));
        // PREVENT/ALLOW MEDIUM REMOVAL
        assertArrayEquals(header(0, 1, 0, 0, 0, 0), run(t, sink, cdb(0x1e, 0, 0, 0, 1)));
        // SEND DIAGNOSTIC : pas de réponse
        assertEquals(0, run(t, sink, cdb(0x1d)).length);
        // commande inconnue (INQUIRY) : clé 5, ASC 0x24
        assertArrayEquals(header(0, 1, 5, 0x24, 0, 0), run(t, sink, cdb(0x12)));
        // écriture refusée comme toute commande inconnue (lecture seule)
        assertArrayEquals(
                header(0, 1, 5, 0x24, 0, 0), run(t, sink, cdb(0x2a, 0, 0, 0, 0, 0, 0, 0, 1, 0)));
        assertEquals(2048L * 2 + 2048, t.bytesRead());
    }

    @Test
    public void getEventStatusAndTocFollowMediaState() throws Exception {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        // 150 secteurs : le point de sortie du TOC vaut exactement 00:04:00 en MSF
        ScsiCdTarget t = new ScsiCdTarget(new PatternImage(150), sink);
        // 1re requête (évènement « nouveau média » : état 1) : classe média demandée, IMMED, 8 octets
        assertArrayEquals(
                cat(header(0, 1, 0, 0, 0, 8), new byte[] {0, 6, 4, 16, 4, 2, 0, 0}),
                run(t, sink, cdb(0x4a, 1, 0, 0, 0x10, 0, 0, 0, 8)));
        // suivante : état stable
        assertArrayEquals(
                cat(header(0, 1, 0, 0, 0, 8), new byte[] {0, 6, 4, 16, 0, 2, 0, 0}),
                run(t, sink, cdb(0x4a, 1, 0, 0, 0x10, 0, 0, 0, 8)));
        // classe non média : réponse de 4 octets
        assertArrayEquals(
                cat(header(0, 1, 0, 0, 0, 4), new byte[] {0, 2, (byte) 0x80, 16}),
                run(t, sink, cdb(0x4a, 1, 0, 0, 0x04, 0, 0, 0, 8)));
        // sans IMMED : commande invalide
        assertArrayEquals(header(0, 1, 5, 0x24, 0, 0), run(t, sink, cdb(0x4a, 0, 0, 0, 0x10, 0, 0, 0, 8)));
        // TOC format 0, MSF, 20 octets
        byte[] toc = new byte[20];
        toc[1] = 18;
        toc[2] = 1;
        toc[3] = 1;
        toc[5] = 0x14;
        toc[6] = 1;
        toc[10] = 2;
        toc[13] = 0x14;
        toc[14] = (byte) 0xaa;
        toc[18] = 4; // 00:04:00
        assertArrayEquals(
                cat(header(0, 1, 0, 0, 0, 20), toc), run(t, sink, cdb(0x43, 2, 0, 0, 0, 0, 0, 0, 20, 0)));
        // TOC en LBA : 150 = 0x000096
        toc[10] = 0;
        toc[18] = 0;
        toc[19] = (byte) 150;
        assertArrayEquals(
                cat(header(0, 1, 0, 0, 0, 20), toc), run(t, sink, cdb(0x43, 0, 0, 0, 0, 0, 0, 0, 20, 0)));
        // format 1 : 12 octets
        byte[] f1 = new byte[12];
        f1[1] = 10;
        f1[2] = 1;
        f1[3] = 1;
        f1[5] = 0x14;
        f1[6] = 1;
        assertArrayEquals(
                cat(header(0, 1, 0, 0, 0, 12), f1), run(t, sink, cdb(0x43, 0, 0, 0, 0, 0, 0, 0, 12, 0x40)));
    }

    @Test
    public void ejectEndsTheSession() throws Exception {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        ScsiCdTarget t = new ScsiCdTarget(new PatternImage(4), sink);
        assertTrue(t.process(cdb(0x1b, 0, 0, 0, 0x01))); // start sans éjection
        assertFalse(t.process(cdb(0x1b, 0, 0, 0, 0x02))); // LOEJ=1 START=0
        assertTrue(sink.size() > 0);
    }

    /** Flux qui lève SocketTimeoutException une fois (inactivité) puis sert les données, puis fin de flux. */
    private static final class TimeoutThenData extends InputStream {
        private final ByteArrayInputStream data;
        private boolean timedOut;

        TimeoutThenData(byte[] data) {
            this.data = new ByteArrayInputStream(data);
        }

        @Override
        public int read() throws IOException {
            throw new UnsupportedOperationException();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (!timedOut) {
                timedOut = true;
                throw new SocketTimeoutException();
            }
            return data.read(b, off, Math.min(len, 5)); // lectures courtes
        }
    }

    @Test
    public void loopSendsKeepaliveSyncReplyAndDisconnect() throws Exception {
        byte[] sync = cdb(0xfe, 1, 2, 3, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88);
        byte[] requests = cat(sync, cdb(0x00), cdb(0x00));
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        PatternImage img = new PatternImage(4);
        final AtomicReference<String> closed = new AtomicReference<>("pas fermé");
        final long[] progress = {-1};
        Ilo3VirtualCd cd = new Ilo3VirtualCd(new TimeoutThenData(requests), sink, img, new VirtualCd.Listener() {
            @Override
            public void onConnected() {
            }

            @Override
            public void onProgress(long bytesRead) {
                progress[0] = bytesRead;
            }

            @Override
            public void onClosed(String reasonOrNull) {
                closed.set(reasonOrNull);
            }
        });
        cd.run();
        byte[] syncReply = header(0, 0, 0, 0, 0, 0);
        System.arraycopy(sync, 4, syncReply, 8, 8);
        assertArrayEquals(
                cat(header(2, 0, 0, 0, 0, 0), syncReply, header(0, 1, 6, 0x28, 0, 0), header(0, 1, 0, 0, 0, 0)),
                sink.toByteArray());
        assertEquals("Connexion média fermée par l'iLO", closed.get());
        assertTrue(img.closed);
        assertFalse(cd.isOpen());
        assertEquals(0, progress[0]);
    }

    @Test
    public void closeSendsDisconnectFlagOnce() throws Exception {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        PatternImage img = new PatternImage(1);
        final AtomicReference<String> closed = new AtomicReference<>("pas fermé");
        final int[] closes = {0};
        Ilo3VirtualCd cd = new Ilo3VirtualCd(new ByteArrayInputStream(new byte[0]), sink, img, new VirtualCd.Listener() {
            @Override
            public void onConnected() {
            }

            @Override
            public void onProgress(long bytesRead) {
            }

            @Override
            public void onClosed(String reasonOrNull) {
                closes[0]++;
                closed.set(reasonOrNull);
            }
        });
        cd.close();
        cd.close();
        assertArrayEquals(header(ScsiCdTarget.FLAG_DISCONNECT, 0, 0, 0, 0, 0), sink.toByteArray());
        assertNull(closed.get());
        assertEquals(1, closes[0]);
        assertTrue(img.closed);
    }

    private static final class Ilo {
        final ServerSocket server;
        final byte[] hello = new byte[34];
        final byte[] reply;
        final byte[] cdbReply;
        final CountDownLatch done = new CountDownLatch(1);

        Ilo(byte[] handshakeReply) throws IOException {
            server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            this.reply = handshakeReply;
            this.cdbReply = new byte[16 + 8];
            Thread t = new Thread(this::serve);
            t.setDaemon(true);
            t.start();
        }

        private void serve() {
            try (Socket s = server.accept()) {
                s.setSoTimeout(5000);
                readFully(s.getInputStream(), hello, 34);
                s.getOutputStream().write(reply);
                s.getOutputStream().flush();
                if (reply[0] == 0x20) {
                    // READ CAPACITY puis lecture de la réponse (24 octets)
                    s.getOutputStream().write(cdb(0x00));
                    s.getOutputStream().write(cdb(0x25));
                    s.getOutputStream().flush();
                    byte[] first = new byte[16];
                    readFully(s.getInputStream(), first, 16);
                    readFully(s.getInputStream(), cdbReply, 24);
                }
            } catch (IOException e) {
                // le test échouera sur les assertions
            } finally {
                done.countDown();
            }
        }

        static void readFully(InputStream in, byte[] b, int n) throws IOException {
            int off = 0;
            while (off < n) {
                int r = in.read(b, off, n - off);
                if (r < 0) {
                    throw new IOException("fin de flux");
                }
                off += r;
            }
        }
    }

    @Test
    public void handshakeSendsMaskedKeyAndServesScsi() throws Exception {
        Ilo ilo = new Ilo(new byte[] {0x20, 0, 0, 1});
        Ilo3RcInfo rc = Ilo3RcInfo.parse(RC_INFO);
        byte[] key = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.ISO_8859_1);
        final CountDownLatch connected = new CountDownLatch(1);
        VirtualCd cd;
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), ilo.server.getLocalPort())) {
            cd = Ilo3VirtualCdFactory.connect(s, rc, key, 2 | 0x80, new PatternImage(10), new VirtualCd.Listener() {
                @Override
                public void onConnected() {
                    connected.countDown();
                }

                @Override
                public void onProgress(long bytesRead) {
                }

                @Override
                public void onClosed(String reasonOrNull) {
                }
            }, () -> { });
            assertTrue(connected.await(5, TimeUnit.SECONDS));
            assertTrue(ilo.done.await(10, TimeUnit.SECONDS));
            cd.close();
        }
        assertEquals(0x10, ilo.hello[0]);
        assertEquals((byte) 0x82, ilo.hello[1]);
        byte[] mask = rc.encKeyText.getBytes(StandardCharsets.ISO_8859_1);
        for (int i = 0; i < 32; i++) {
            assertEquals((byte) (key[i] ^ mask[i % mask.length]), ilo.hello[2 + i]);
        }
        // réponse à READ CAPACITY (le 1er CDB TEST UNIT READY avait consommé « média changé »)
        assertArrayEquals(
                cat(header(0, 1, 0, 0, 0, 8), new byte[] {0, 0, 0, 9, 0, 0, 8, 0}), ilo.cdbReply);
    }

    @Test
    public void rejectedHandshakeReportsIloCode() throws Exception {
        Ilo ilo = new Ilo(new byte[] {35, 0, 0, 0});
        Ilo3RcInfo rc = Ilo3RcInfo.parse(RC_INFO);
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), ilo.server.getLocalPort())) {
            Ilo3VirtualCdFactory.connect(s, rc, "k".getBytes(StandardCharsets.ISO_8859_1), 2, new PatternImage(1),
                    null, () -> { });
            fail("la poignée de main aurait dû être refusée");
        } catch (IOException e) {
            assertNotNull(e.getMessage());
            assertTrue(e.getMessage(), e.getMessage().contains("licencié"));
        }
        assertArrayEquals(
                new byte[] {0x10, 0x02}, Arrays.copyOf(ilo.hello, 2));
    }
}
