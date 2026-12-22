package eu.lerenard.ilo.core.vmedia.lo100;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloSessionContext;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.tls.CertificatePin;
import eu.lerenard.ilo.core.vmedia.ImageSource;
import eu.lerenard.ilo.core.vmedia.VirtualCd;
import eu.lerenard.ilo.core.web.Lo100Web;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Test;

/**
 * Montage de bout en bout contre un faux BMC : page {@code kvms.html}, poignée de main Mahogany, message 153,
 * connexion de stockage du BMC vers le client, lectures SCSI, état « connecté », puis démontage par le message 154.
 */
public class Lo100VirtualMediaTest {
    private static final byte[] IMAGE = TestIso.build(2 * 1024 * 1024);
    private static final String NAME = "C:\\Renard\\boot.iso";

    /** Image en mémoire qui sait si elle a été fermée. */
    private static final class MemoryImage implements ImageSource {
        volatile boolean closed;

        @Override
        public long length() {
            return IMAGE.length;
        }

        @Override
        public int read(long pos, byte[] b, int off, int len) {
            if (pos >= IMAGE.length) {
                return -1;
            }
            int n = (int) Math.min(len, IMAGE.length - pos);
            System.arraycopy(IMAGE, (int) pos, b, off, n);
            return n;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private final List<String> events = new CopyOnWriteArrayList<>();
    private final VirtualCd.Listener listener = new VirtualCd.Listener() {
        @Override
        public void onConnected() {
            events.add("connected");
        }

        @Override
        public void onProgress(long bytesRead) {
            events.add("progress");
        }

        @Override
        public void onClosed(String reasonOrNull) {
            events.add("closed:" + reasonOrNull);
        }
    };

    private FakeBmc bmc;

    @After
    public void tearDown() {
        if (bmc != null) {
            bmc.close();
        }
    }

    /** Faux BMC : HTTP (kvms.html) et Mahogany. */
    private static final class FakeBmc {
        final ServerSocket http = loopback();
        final ServerSocket kvm = loopback();
        final int storageFlags;
        final int connectStatus;
        /** Vrai : la session démarre en lecture seule et n'obtient le stockage qu'après la demande de contrôle. */
        final boolean needsControl;
        final CountDownLatch scriptDone = new CountDownLatch(1);
        final CountDownLatch disconnectSeen = new CountDownLatch(1);
        final AtomicReference<byte[]> connectMessage = new AtomicReference<>();
        final AtomicReference<byte[]> pvd = new AtomicReference<>();
        final AtomicReference<byte[]> capacity = new AtomicReference<>();
        final AtomicReference<Throwable> error = new AtomicReference<>();
        volatile boolean sawClientDisconnect;
        volatile boolean controlRequested;

        FakeBmc(int storageFlags, int connectStatus) {
            this(storageFlags, connectStatus, false);
        }

        FakeBmc(int storageFlags, int connectStatus, boolean needsControl) {
            this.storageFlags = storageFlags;
            this.connectStatus = connectStatus;
            this.needsControl = needsControl;
            daemon(this::serveHttp, "fake-http");
            daemon(this::serveMahogany, "fake-mahogany");
        }

        private static ServerSocket loopback() {
            try {
                return new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }

        private static void daemon(Runnable r, String name) {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            t.start();
        }

        void close() {
            try {
                http.close();
                kvm.close();
            } catch (IOException ignored) {
                // test terminé
            }
        }

        private void serveHttp() {
            try {
                while (true) {
                    Socket s = http.accept();
                    InputStream in = s.getInputStream();
                    int state = 0;
                    while (state < 4) { // jusqu'à la ligne vide de fin d'en-têtes
                        int c = in.read();
                        if (c < 0) {
                            break;
                        }
                        state = (c == '\r' && (state == 0 || state == 2)) || (c == '\n' && (state == 1 || state == 3))
                                ? state + 1 : (c == '\r' ? 1 : 0);
                    }
                    String body = "<PARAM NAME=\"NonSecure_KVMPort\" VALUE=\"" + kvm.getLocalPort() + "\">\n"
                            + "<PARAM NAME=\"sessiontype\" VALUE=\"kvm\" >\n<PARAM NAME=\"port\" VALUE=\"5901\" >\n"
                            + "<PARAM NAME=\"ipaddress\" VALUE=\"127.0.0.1\" >\n"
                            + "<PARAM NAME=\"httpdata\" VALUE=\"" + "ab".repeat(48) + "\" >\n"
                            + "<PARAM NAME=\"username\" VALUE=\"admin\" >\n";
                    byte[] b = body.getBytes(StandardCharsets.ISO_8859_1);
                    OutputStream out = s.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: " + b.length
                            + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    out.write(b);
                    out.flush();
                    s.close();
                }
            } catch (IOException e) {
                // fermeture du faux serveur
            }
        }

        private void serveMahogany() {
            try (Socket s = kvm.accept()) {
                DataInputStream in = new DataInputStream(s.getInputStream());
                OutputStream out = s.getOutputStream();
                byte[] nop = new byte[8];
                in.readFully(nop);
                assertEquals((byte) 210, nop[0]);
                out.write(serverHandshake());
                byte[] hs = new byte[eu.lerenard.ilo.core.kvm.lo100.Lo100Wire.clientHandshake("u", "t").length];
                in.readFully(hs);
                assertEquals((byte) 221, hs[0]);
                if (needsControl) {
                    out.write(multiUserState(0x01 | 0x08)); // lecture seule, contrôle prenable, pas de stockage
                    out.flush();
                    // la console demande le contrôle, puis les indicateurs de verrouillage et le mode vidéo
                    assertEquals(211, in.readUnsignedByte());
                    assertEquals(0, in.readUnsignedByte());
                    assertEquals(193, in.readUnsignedByte());
                    assertEquals(0, in.readUnsignedByte());
                    assertEquals(241, in.readUnsignedByte());
                    assertEquals(0, in.readUnsignedByte());
                    controlRequested = true;
                }
                out.write(multiUserState(storageFlags));
                out.flush();
                // StorageClientConnect
                assertEquals(153, in.readUnsignedByte());
                byte[] body = new byte[1056];
                in.readFully(body);
                connectMessage.set(body);
                if (connectStatus == 0) {
                    storageSession(body, out);
                } else {
                    out.write(storageStatus(body, connectStatus));
                    out.flush();
                }
                // la session se termine : message 154 puis ClientDisconnect (216)
                int cmd = in.read();
                if (cmd == 154) {
                    in.readUnsignedByte();
                    sawClientDisconnect = true;
                    disconnectSeen.countDown();
                    out.write(storageStatus(body, 1));
                    out.flush();
                    cmd = in.read();
                }
                // lecture jusqu'à la fermeture
                while (cmd >= 0) {
                    cmd = in.read();
                }
            } catch (Throwable t) {
                error.compareAndSet(null, t);
            } finally {
                scriptDone.countDown();
                disconnectSeen.countDown();
            }
        }

        private static byte[] serverHandshake() {
            byte[] m = new byte[33];
            m[0] = (byte) 200;
            return m;
        }

        private static byte[] multiUserState(int f) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(197);
            o.write(f);
            o.write(f >> 8);
            o.write(f >> 16);
            o.write(f >> 24);
            o.write(5);
            o.write(0);
            o.write(0x01 | 0x80);
            o.write(0);
            byte[] n = "admin".getBytes(StandardCharsets.ISO_8859_1);
            o.write(n, 0, n.length);
            return o.toByteArray();
        }

        /** Le BMC se connecte au client, joue des commandes SCSI et annonce l'état « connecté ». */
        private void storageSession(byte[] body, OutputStream mahogany) throws IOException {
            byte[] ip = Arrays.copyOfRange(body, 12, 16);
            int port = (body[18] & 0xFF) | (body[19] & 0xFF) << 8;
            int chars = body[20] & 0xFF;
            int type = body[22];
            String path = new String(body, 32, chars * 2, StandardCharsets.UTF_16LE);
            assertEquals(NAME, path);
            assertEquals(11, type);
            daemon(() -> {
                try (BmcClient c = new BmcClient(InetAddress.getByAddress(ip), port)) {
                    byte[] r = c.connect(type, path);
                    assertEquals(1, r[3]);
                    synchronized (mahogany) {
                        mahogany.write(storageStatus(body, 0));
                        mahogany.flush();
                    }
                    assertEquals(0, c.command(0, 0, 0, 0, 0, 0, 0).status);
                    capacity.set(c.command(8, 0x25, 0, 0, 0, 0, 0, 0, 0, 0, 0).data);
                    pvd.set(c.command(2048, 0x28, 0, 0, 0, 0, 16, 0, 0, 1, 0).data);
                    scriptDone.countDown();
                    // le BMC garde la connexion ouverte jusqu'au démontage
                    disconnectSeen.await(10, TimeUnit.SECONDS);
                } catch (Throwable t) {
                    error.compareAndSet(null, t);
                    scriptDone.countDown();
                }
            }, "fake-bmc-storage");
        }

        /** {@code StorageStatus} (137) : partage 0 dans l'état demandé. */
        private static byte[] storageStatus(byte[] connect, int status0) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(137);
            o.write(connect, 0, 16); // adresse
            o.write(0); // index 0
            o.write(0xFF); // index 1
            o.write(connect, 18, 2); // port
            o.write(connect[20]); // longueur du chemin 0
            o.write(0);
            o.write(connect[22]); // type 0
            o.write(0xFF);
            o.write(status0);
            o.write(4); // partage 1 : non connecté
            o.write(1); // IPv4
            o.write(new byte[5], 0, 5);
            o.write(connect, 32, 512);
            o.write(new byte[512], 0, 512);
            return o.toByteArray();
        }
    }

    private IloSessionContext context(FakeBmc b) {
        return new IloSessionContext() {
            @Override
            public String host() {
                return "127.0.0.1";
            }

            @Override
            public String user() {
                return "admin";
            }

            @Override
            public String password() {
                return "test";
            }

            @Override
            public Generation generation() {
                return Generation.LO100;
            }

            @Override
            public CertificatePin pin() {
                return CertificatePin.trustOnce();
            }

            @Override
            public Socket openTcp(int port, int timeoutMs) throws IOException {
                Socket s = new Socket(InetAddress.getLoopbackAddress(), port);
                s.setSoTimeout(timeoutMs);
                return s;
            }

            @Override
            public Socket openTls(int port, int timeoutMs) throws IOException {
                throw new IOException("pas de TLS sur le LO100");
            }

            @Override
            public HttpWire.Opener httpsOpener() {
                return () -> openTls(443, 1000);
            }

            @Override
            public WebSession newWebSession() {
                return new Lo100Web(() -> openTcp(b.http.getLocalPort(), 5000), "127.0.0.1", "admin", "test");
            }
        };
    }

    @Test
    public void mountsReadsAndUnmountsLikeTheApplet() throws Exception {
        bmc = new FakeBmc(0x100 | 0x2000, 0);
        MemoryImage img = new MemoryImage();
        Lo100VirtualMedia m = Lo100VirtualMedia.mount(context(bmc), img, NAME, 0, listener, null);
        assertTrue(m.isOpen());
        assertTrue(events.contains("connected"));
        assertTrue("script du BMC", bmc.scriptDone.await(10, TimeUnit.SECONDS));
        assertNull(String.valueOf(bmc.error.get()), bmc.error.get());
        assertArrayEquals(new byte[] {0, 0, 3, (byte) 0xFF, 0, 0, 8, 0}, bmc.capacity.get());
        assertArrayEquals(Arrays.copyOfRange(IMAGE, 16 * 2048, 17 * 2048), bmc.pvd.get());
        assertEquals(2048, m.bytesRead());
        assertEquals(3, m.commands());
        assertFalse(img.closed);

        m.close();
        assertTrue("154 reçu par le BMC", bmc.disconnectSeen.await(5, TimeUnit.SECONDS));
        assertTrue(bmc.sawClientDisconnect);
        assertFalse(m.isOpen());
        assertTrue("image fermée", img.closed);
        assertEquals(1, events.stream().filter(e -> e.startsWith("closed:")).count());
        assertTrue(events.contains("closed:null"));
        m.close(); // idempotent
        assertEquals(1, events.stream().filter(e -> e.startsWith("closed:")).count());
        assertNull(String.valueOf(bmc.error.get()), bmc.error.get());
    }

    @Test
    public void asksForFullControlWhenTheSessionStartsViewOnly() throws Exception {
        bmc = new FakeBmc(0x100 | 0x2000, 0, true);
        MemoryImage img = new MemoryImage();
        Lo100VirtualMedia m = Lo100VirtualMedia.mount(context(bmc), img, NAME, 0, listener, null);
        try {
            assertTrue(bmc.controlRequested);
            assertTrue(events.contains("connected"));
            assertTrue(bmc.scriptDone.await(10, TimeUnit.SECONDS));
            assertNull(String.valueOf(bmc.error.get()), bmc.error.get());
        } finally {
            m.close();
        }
    }

    @Test
    public void refusesWhenTheBmcDoesNotAllowStorage() throws Exception {
        bmc = new FakeBmc(0, 0);
        MemoryImage img = new MemoryImage();
        try {
            Lo100VirtualMedia.mount(context(bmc), img, NAME, 0, listener, null);
            fail();
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("n'autorise pas le média virtuel"));
        }
        assertTrue("image fermée après l'échec", img.closed);
        assertFalse(events.contains("connected"));
    }

    @Test
    public void reportsAConnectFailureFromTheBmc() throws Exception {
        bmc = new FakeBmc(0x100, 2);
        MemoryImage img = new MemoryImage();
        try {
            Lo100VirtualMedia.mount(context(bmc), img, NAME, 0, listener, null);
            fail();
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("n'a pas pu se connecter"));
        }
        assertTrue(img.closed);
    }
}
