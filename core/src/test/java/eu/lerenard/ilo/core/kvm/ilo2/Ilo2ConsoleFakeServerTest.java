package eu.lerenard.ilo.core.kvm.ilo2;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloSessionContext;
import eu.lerenard.ilo.core.kvm.ConsoleBusyException;
import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameBuffer;
import eu.lerenard.ilo.core.kvm.FrameSink;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.tls.CertificatePin;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Console iLO 2 contre un faux iLO local : page {@code /drc2fram.htm} HTTP en clair, socket KVM avec
 * chiffrement RC4 appliqué des deux côtés. Vérifie la chaîne de connexion, le déclencheur
 * {@code ESC [ R}, le décodage vidéo, la rotation de clé (commande 9), la prise de contrôle
 * (commande 10), les messages clavier/souris et le logout web.
 */
public class Ilo2ConsoleFakeServerTest {
    private static final byte[] SEED_B = hex("0123456789ABCDEF0123456789ABCDEF"); // serveur → client
    private static final byte[] SEED_C = hex("FEDCBA9876543210FEDCBA9876543210"); // client → serveur
    private static final int KEY_INDEX = 4023106;

    private ServerSocket kvm;
    private ServerSocket http;
    private volatile String page;
    private final AtomicInteger logouts = new AtomicInteger();
    private final AtomicInteger consolePages = new AtomicInteger();
    private final AtomicInteger seizes = new AtomicInteger();
    private volatile String pageAfterSeize;
    private volatile Thread kvmThread;
    private volatile Throwable kvmFailure;

    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }

    @Before
    public void start() throws Exception {
        kvm = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        http = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        page = Ilo2ConsoleParamsTest.page(Ilo2ConsoleParamsTest.ticketB64(':'), kvm.getLocalPort(), true, false);
        Thread t = new Thread(() -> {
            while (!http.isClosed()) {
                try (Socket s = http.accept()) {
                    serveHttp(s);
                } catch (IOException e) {
                    return;
                }
            }
        }, "fake-http");
        t.setDaemon(true);
        t.start();
    }

    @After
    public void stop() throws Exception {
        kvm.close();
        http.close();
    }

    private void serveHttp(Socket s) throws IOException {
        InputStream in = s.getInputStream();
        StringBuilder req = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            req.append((char) c);
            if (req.toString().endsWith("\r\n\r\n")) {
                break;
            }
        }
        String line = req.toString().split("\r\n")[0];
        String body;
        if (line.contains("/logout.htm")) {
            logouts.incrementAndGet();
            body = "bye";
        } else if (line.contains("/seizepg.htm")) {
            seizes.incrementAndGet();
            if (pageAfterSeize != null) {
                page = pageAfterSeize;
            }
            body = "seizing";
        } else {
            body = page;
            consolePages.incrementAndGet();
        }
        byte[] b = body.getBytes(StandardCharsets.ISO_8859_1);
        OutputStream out = s.getOutputStream();
        out.write(("HTTP/1.1 200 OK\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.ISO_8859_1));
        out.write(b);
        out.flush();
    }

    /** Contexte : sockets en clair vers le faux serveur, session web = HttpWire sur le faux HTTP. */
    private IloSessionContext context() {
        final int httpPort = http.getLocalPort();
        final HttpWire.Opener opener = () -> new Socket(InetAddress.getLoopbackAddress(), httpPort);
        return new IloSessionContext() {
            @Override
            public String host() {
                return "127.0.0.1";
            }

            @Override
            public String user() {
                return "u";
            }

            @Override
            public String password() {
                return "p";
            }

            @Override
            public Generation generation() {
                return Generation.ILO2;
            }

            @Override
            public CertificatePin pin() {
                return CertificatePin.trustOnce();
            }

            @Override
            public Socket openTcp(int port, int timeoutMs) throws IOException {
                return new Socket(InetAddress.getLoopbackAddress(), port);
            }

            @Override
            public Socket openTls(int port, int timeoutMs) {
                throw new UnsupportedOperationException();
            }

            @Override
            public HttpWire.Opener httpsOpener() {
                return opener;
            }

            @Override
            public WebSession newWebSession() {
                return new WebSession() {
                    private boolean open = true;

                    @Override
                    public HttpWire.Response get(String path) throws IOException {
                        return HttpWire.get(opener, "127.0.0.1", path, null);
                    }

                    @Override
                    public HttpWire.Response post(String path, String contentType, byte[] body) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public String cookieHeader() {
                        return "hp-iLO-Session=fake";
                    }

                    @Override
                    public String sessionKey() {
                        return null;
                    }

                    @Override
                    public synchronized void close() {
                        if (open) {
                            open = false;
                            try {
                                HttpWire.get(opener, "127.0.0.1", "/logout.htm", null);
                            } catch (IOException ignored) {
                                // sans objet dans ce test
                            }
                        }
                    }
                };
            }
        };
    }

    // ---- côté serveur : écriture de bits DVC -------------------------------------------------

    private static void field(List<Integer> bits, long value, int n) {
        for (int b = n - 1; b >= 0; b--) {
            bits.add((int) ((value >> b) & 1));
        }
    }

    private static byte[] bytes(List<Integer> bits) {
        List<Integer> b = new ArrayList<>(bits);
        while (b.size() % 8 != 0) {
            b.add(0);
        }
        byte[] out = new byte[b.size() / 8];
        for (int i = 0; i < b.size(); i += 8) {
            int v = 0;
            for (int k = 0; k < 8; k++) {
                v |= b.get(i + k) << k;
            }
            out[i / 8] = (byte) v;
        }
        return out;
    }

    /** Remise à zéro du décodeur (HUNT) puis définition du mode : {@code w}×{@code h} blocs + {@code c} lignes. */
    private static byte[] modeSet(int w, int h, int c) {
        List<Integer> bits = new ArrayList<>(List.of(1, 0, 1, 1, 0, 0));
        field(bits, w, 7);
        field(bits, h, 7);
        field(bits, c, 4);
        byte[] tail = bytes(bits);
        byte[] out = new byte[6 + tail.length];
        out[5] = 1;
        System.arraycopy(tail, 0, out, 6, tail.length);
        return out;
    }

    private static byte[] firmware(int cmd, int... params) {
        List<Integer> bits = new ArrayList<>(List.of(1, 0, 1, 1, 1));
        for (int p : params) {
            field(bits, p, 8);
            bits.add(1);
        }
        field(bits, cmd, 8);
        bits.add(0);
        return bytes(bits);
    }

    private static void sendEncrypted(OutputStream out, Ilo2Rc4 rc4, byte[] plain) throws IOException {
        byte[] c = plain.clone();
        rc4.xor(c, 0, c.length);
        out.write(c);
        out.flush();
    }

    /** Faux serveur KVM : une connexion, déroulé complet puis lecture des messages du client. */
    private void runKvmServer(byte[] expectedLogin, final CountDownLatch clientMessagesRead,
            final List<byte[]> received, final boolean seizeAtEnd) {
        kvmThread = new Thread(() -> {
            try (Socket s = kvm.accept()) {
                s.setSoTimeout(10_000);
                DataInputStream in = new DataInputStream(s.getInputStream());
                OutputStream out = s.getOutputStream();
                Ilo2Rc4 fromClient = new Ilo2Rc4(SEED_C);
                Ilo2Rc4 toClient = new Ilo2Rc4(SEED_B);
                byte[] header = new byte[6];
                in.readFully(header);
                assertArrayEquals(new byte[] {(byte) 0xFF, (byte) 0xC0, (byte) (KEY_INDEX >>> 24),
                    (byte) (KEY_INDEX >>> 16), (byte) (KEY_INDEX >>> 8), (byte) KEY_INDEX}, header);
                byte[] login = new byte[expectedLogin.length];
                in.readFully(login);
                fromClient.xor(login, 0, login.length);
                assertArrayEquals(expectedLogin, login);

                out.write(new byte[] {(byte) 0xFF, (byte) 0xFB, 0x01, (byte) 0xFF, (byte) 0xFD, 0x00});
                out.write(new byte[] {0x1B, '[', 'R'});
                out.flush();
                sendEncrypted(out, toClient, modeSet(2, 1, 3)); // 32 × 19
                byte[] rekey = firmware(9);
                sendEncrypted(out, toClient, rekey);
                toClient.updateKey(); // les deux sens tournent ensemble (applet : cim.change_key)
                fromClient.updateKey();
                sendEncrypted(out, toClient, firmware(3, 25)); // cadence : prouve la clé tournée
                // messages du client : souris, 'a', Ctrl+Alt+Suppr, texte
                int[] sizes = seizeAtEnd ? new int[] {4, 1, 6, 3, 3} : new int[] {4, 1, 6, 3, 3, 3, 8, 8, 3};
                for (int n : sizes) {
                    byte[] msg = new byte[n];
                    in.readFully(msg);
                    fromClient.xor(msg, 0, msg.length);
                    received.add(msg);
                }
                clientMessagesRead.countDown();
                if (seizeAtEnd) {
                    sendEncrypted(out, toClient, modeSet(2, 1, 3)); // resynchronise le décodeur (HUNT)
                    sendEncrypted(out, toClient, firmware(10));
                    s.getInputStream().read(); // attend la fermeture côté client
                } else {
                    s.getInputStream().read();
                }
            } catch (Throwable t) {
                kvmFailure = t;
                clientMessagesRead.countDown();
            }
        }, "fake-kvm");
        kvmThread.setDaemon(true);
        kvmThread.start();
    }

    private static final class Recorder implements FrameSink {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch connected = new CountDownLatch(1);
        final CountDownLatch framerate = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);
        final CountDownLatch seized = new CountDownLatch(1);
        volatile String closedReason = "non fermée";

        @Override
        public void onConnected() {
            log.add("connected");
            connected.countDown();
        }

        @Override
        public void onResize(int w, int h) {
            log.add("resize " + w + "x" + h);
        }

        @Override
        public void onBlock(int x, int y, int w, int h, int[] argb) {
            log.add("block");
        }

        @Override
        public void onStatus(String field, String text) {
            log.add("status " + field + "=" + text);
            if ("framerate".equals(field)) {
                framerate.countDown();
            }
        }

        @Override
        public void onSeized() {
            log.add("seized");
            seized.countDown();
        }

        @Override
        public void onClosed(String reasonOrNull) {
            closedReason = reasonOrNull;
            log.add("closed");
            closed.countDown();
        }
    }

    private static byte[] expectedLogin() {
        return ("\u001b[7\u001b[9\u001b[4" + "0x1\r" + Ilo2ConsoleParamsTest.TOKEN + "\r")
                .getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    public void fullSessionWithKeyRotationInputsAndLogout() throws Exception {
        CountDownLatch read = new CountDownLatch(1);
        List<byte[]> received = Collections.synchronizedList(new ArrayList<byte[]>());
        runKvmServer(expectedLogin(), read, received, false);
        Recorder rec = new Recorder();
        FrameBuffer fb = new FrameBuffer(rec);
        ConsoleSession console = new Ilo2Console().open(context(), fb, ConsoleMode.NEW);
        try {
            assertTrue("connecté", rec.connected.await(10, TimeUnit.SECONDS));
            assertTrue("cadence reçue après rotation de clé", rec.framerate.await(10, TimeUnit.SECONDS));
            assertEquals(32, fb.width());
            assertEquals(19, fb.height());
            assertTrue(rec.log.contains("status 1=DVC Mode (RC4-128 bit)"));
            assertTrue(rec.log.contains("status framerate=25"));
            assertTrue(console.isOpen());

            console.mouseMove(5, -3);
            console.keyDown(0x04);
            console.ctrlAltDel();
            console.mouseButton(1, true);
            console.typeText("ab\n");
            // typeText part en dernier : "ab\r"
            console.setAbsoluteMouse(true);
            console.mouseMoveTo(16, 9);
            console.mouseMoveTo(20, 10);
            console.setAbsoluteMouse(false);
            assertTrue(read.await(10, TimeUnit.SECONDS));
            assertNull("serveur factice : " + kvmFailure, kvmFailure);
            assertArrayEquals(new byte[] {(byte) 0xFF, (byte) 0xD0, 5, 3}, received.get(0));
            assertArrayEquals(new byte[] {'a'}, received.get(1));
            assertArrayEquals("\u001b[2\u001b[\u007f".getBytes(StandardCharsets.ISO_8859_1), received.get(2));
            assertArrayEquals(new byte[] {(byte) 0xFF, (byte) 0xD1, 4}, received.get(3));
            assertArrayEquals(new byte[] {'a', 'b', '\r'}, received.get(4));
            // « High Performance Mouse » : FF D5 01, puis paquets étendus (dx, dy puis x et y sur 0..3000, grand-boutiste)
            assertArrayEquals(new byte[] {(byte) 0xFF, (byte) 0xD5, 1}, received.get(5));
            assertArrayEquals(new byte[] {(byte) 0xFF, (byte) 0xD0, 0, 0, 0x05, (byte) 0xDC, 0x05, (byte) 0x8D}, received.get(6));
            assertArrayEquals(new byte[] {(byte) 0xFF, (byte) 0xD0, 4, (byte) 0xFF, 0x07, 0x53, 0x06, 0x2A}, received.get(7));
            assertArrayEquals(new byte[] {(byte) 0xFF, (byte) 0xD5, 2}, received.get(8));
        } finally {
            console.close();
        }
        assertFalse(console.isOpen());
        assertTrue(rec.closed.await(5, TimeUnit.SECONDS));
        assertNull(rec.closedReason);
        assertEquals("logout web", 1, logouts.get());
        assertEquals(1, consolePages.get());
    }

    @Test
    public void firmwareSeizeCommandNotifiesAndClosesWithLogout() throws Exception {
        CountDownLatch read = new CountDownLatch(1);
        List<byte[]> received = Collections.synchronizedList(new ArrayList<byte[]>());
        runKvmServer(expectedLogin(), read, received, true);
        Recorder rec = new Recorder();
        ConsoleSession console = new Ilo2Console().open(context(), rec, ConsoleMode.NEW);
        try {
            assertTrue(rec.framerate.await(10, TimeUnit.SECONDS));
            console.mouseMove(5, -3);
            console.keyDown(0x04);
            console.ctrlAltDel();
            console.mouseButton(1, true);
            console.typeText("ab\n");
            assertTrue(read.await(10, TimeUnit.SECONDS));
            assertTrue("prise de contrôle signalée", rec.seized.await(10, TimeUnit.SECONDS));
            assertTrue(rec.closed.await(10, TimeUnit.SECONDS));
            assertEquals("Console prise par un autre client", rec.closedReason);
            assertFalse(console.isOpen());
            assertEquals(1, logouts.get());
        } finally {
            console.close();
        }
    }

    @Test
    public void busyConsoleRaisesBusyExceptionWithoutSharing() throws Exception {
        page = Ilo2ConsoleParamsTest.page("", kvm.getLocalPort(), true, true);
        Recorder rec = new Recorder();
        try {
            new Ilo2Console().open(context(), rec, ConsoleMode.NEW);
            fail("ConsoleBusyException attendue");
        } catch (ConsoleBusyException e) {
            assertFalse(e.canShare());
        }
        assertEquals("la session web est fermée", 1, logouts.get());
    }

    @Test
    public void seizeIsRefusedWhenTheIloDisablesIt() throws Exception {
        page = Ilo2ConsoleParamsTest.page("", kvm.getLocalPort(), true, true) + "index_rcseize=1;\n";
        try {
            new Ilo2Console().open(context(), new Recorder(), ConsoleMode.SEIZE);
            fail("ConsoleBusyException attendue");
        } catch (ConsoleBusyException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("désactivée"));
            assertFalse(e.canShare());
        }
        assertEquals("aucune prise de contrôle demandée", 0, seizes.get());
        assertEquals(1, logouts.get());
    }

    @Test
    public void seizeLoadsSeizePageThenConnectsOnceTheConsoleIsFree() throws Exception {
        // Page d'occupation (index_rcseize=0 : prise de contrôle autorisée), libre après /seizepg.htm.
        page = Ilo2ConsoleParamsTest.page("", kvm.getLocalPort(), true, true) + "index_rcseize=0;\n";
        pageAfterSeize = Ilo2ConsoleParamsTest.page(Ilo2ConsoleParamsTest.ticketB64(':'), kvm.getLocalPort(), true,
                false);
        CountDownLatch read = new CountDownLatch(1);
        runKvmServer(expectedLogin(), read, Collections.synchronizedList(new ArrayList<byte[]>()), false);
        Recorder rec = new Recorder();
        ConsoleSession console = new Ilo2Console().open(context(), rec, ConsoleMode.SEIZE);
        try {
            assertTrue(rec.connected.await(10, TimeUnit.SECONDS));
            assertEquals(1, seizes.get());
        } finally {
            console.close();
        }
    }

    @Test
    public void retriesWholeSequenceWhenPortIsRefused() throws Exception {
        // Premier essai : port fermé (fenêtre d'écoute passée) ; l'écoute n'existe qu'au second.
        int closedPort;
        try (ServerSocket tmp = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = tmp.getLocalPort();
        }
        final int openPort = kvm.getLocalPort();
        page = Ilo2ConsoleParamsTest.page(Ilo2ConsoleParamsTest.ticketB64(':'), closedPort, true, false);
        final String goodPage = Ilo2ConsoleParamsTest.page(Ilo2ConsoleParamsTest.ticketB64(':'), openPort, true,
                false);
        Thread switcher = new Thread(() -> {
            while (consolePages.get() < 1) {
                Thread.yield();
            }
            page = goodPage;
        });
        switcher.setDaemon(true);
        switcher.start();
        CountDownLatch read = new CountDownLatch(1);
        runKvmServer(expectedLogin(), read, Collections.synchronizedList(new ArrayList<byte[]>()), false);
        Recorder rec = new Recorder();
        ConsoleSession console = new Ilo2Console().open(context(), rec, ConsoleMode.NEW);
        try {
            assertTrue(rec.connected.await(10, TimeUnit.SECONDS));
            assertEquals("deux lectures de la page console", 2, consolePages.get());
            assertEquals("une session web fermée entre les essais", 1, logouts.get());
        } finally {
            console.close();
        }
    }
}
