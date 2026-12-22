package eu.lerenard.ilo.core.vmedia;

import static org.junit.Assert.*;

import com.sun.net.httpserver.HttpServer;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloSessionContext;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.tls.CertificatePin;
import eu.lerenard.ilo.core.web.Ilo2Web;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class Ilo2VirtualCdFactoryTest {
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();
    private static final byte[] HELLO = hex("1082695010c4cf542eb9e6013f5e4c370ce0");
    private static final String SEED = "000102030405060708090a0b0c0d0e0f";
    private static final List<String> WEB_FLOW = List.of("/", "/index.htm", "/vtd028.htm", "/logout.htm");

    @Test
    public void mountsImageAndServesReadOnlyScsiUntilDisconnect() throws Exception {
        try (Loopback ilo = new Loopback("var info0=\"" + SEED + "\"; var info1=\"%d\";")) {
            FutureTask<Void> peer = ilo.serve(s -> {
                var in = s.getInputStream();
                var out = s.getOutputStream();
                assertArrayEquals(HELLO, in.readNBytes(18));
                out.write(hex("20000102"));
                out.write(hex("000000000000000000000000")); // TEST UNIT READY clears media-changed state
                assertArrayEquals(hex("dec0ad0b000000000106280000000000"), in.readNBytes(16));
                out.write(hex("280000000001000001000000")); // READ(10), sector 1
                assertArrayEquals(hex("dec0ad0b000000000100000000080000"), in.readNBytes(16));
                byte[] sector = new byte[2048];
                Arrays.fill(sector, (byte) 0x5a);
                assertArrayEquals(sector, in.readNBytes(2048));
                byte[] reply;
                do {
                    reply = in.readNBytes(16);
                } while (Arrays.equals(reply, hex("dec0ad0b020000000000000000000000")));
                assertArrayEquals(hex("dec0ad0b040000000000000000000000"), reply);
                assertEquals(-1, in.read());
                return null;
            });
            TestImage image = new TestImage();
            MediaEvents events = new MediaEvents();
            VirtualCd cd = new Ilo2VirtualCdFactory().mount(ilo, image, events);
            try {
                assertTrue(cd.isOpen());
                assertEquals(List.of("/", "/index.htm", "/vtd028.htm"), ilo.paths);
                assertEquals(2048L, events.progress.get(5, TimeUnit.SECONDS).longValue());
                assertEquals(2048L, cd.bytesRead());
            } finally {
                cd.close();
            }
            cd.close();
            peer.get(5, TimeUnit.SECONDS);
            assertFalse(cd.isOpen());
            assertEquals(1, image.closes);
            assertEquals(1, events.closes);
            assertEquals(WEB_FLOW, ilo.paths);
        }
    }

    @Test
    public void licenseRefusalClosesSocketAndWebWithoutConsumingImage() throws Exception {
        try (Loopback ilo = new Loopback("<PARAM NAME='INFO0' VALUE='" + SEED + "'><PARAM NAME=INFO1 VALUE=\"%d\">")) {
            FutureTask<Void> peer = ilo.serve(s -> {
                assertArrayEquals(HELLO, s.getInputStream().readNBytes(18));
                s.getOutputStream().write(hex("23000000"));
                assertEquals(-1, s.getInputStream().read());
                return null;
            });
            TestImage image = new TestImage();
            IOException error = assertThrows(IOException.class,
                    () -> new Ilo2VirtualCdFactory().mount(ilo, image, new MediaEvents()));
            assertTrue(error.getMessage().contains("non licencié"));
            peer.get(5, TimeUnit.SECONDS);
            assertEquals(0, image.closes);
            assertEquals(WEB_FLOW, ilo.paths);
        }
    }

    @Test
    public void readsTheVariableNamesUsedByTheRealAppletPage() throws Exception {
        try (Loopback ilo = new Loopback("info0v=\"" + SEED + "\";\ninfo1v=\"%d\";")) {
            FutureTask<Void> peer = ilo.serve(s -> {
                assertArrayEquals(HELLO, s.getInputStream().readNBytes(18));
                s.getOutputStream().write(hex("23000000"));
                assertEquals(-1, s.getInputStream().read());
                return null;
            });
            TestImage image = new TestImage();
            IOException error = assertThrows(IOException.class,
                    () -> new Ilo2VirtualCdFactory().mount(ilo, image, new MediaEvents()));
            assertTrue(error.getMessage().contains("non licencié"));
            peer.get(5, TimeUnit.SECONDS);
            assertEquals(0, image.closes);
        }
    }

    private static byte[] hex(String s) {
        return HexFormat.of().parseHex(s);
    }

    private static final class TestImage implements ImageSource {
        int closes;

        @Override public long length() { return 4096; }
        @Override public int read(long pos, byte[] bytes, int off, int len) {
            assertEquals(2048, pos);
            Arrays.fill(bytes, off, off + len, (byte) 0x5a);
            return len;
        }
        @Override public void close() { closes++; }
    }

    private static final class MediaEvents implements VirtualCd.Listener {
        final CompletableFuture<Long> progress = new CompletableFuture<>();
        int closes;

        @Override public void onConnected() { }
        @Override public void onProgress(long bytesRead) {
            if (bytesRead > 0) {
                progress.complete(bytesRead);
            }
        }
        @Override public void onClosed(String reason) {
            assertNull(reason);
            closes++;
        }
    }

    private interface Peer {
        Void run(Socket socket) throws IOException;
    }

    private static final class Loopback implements IloSessionContext, AutoCloseable {
        final HttpServer http;
        final ServerSocket media;
        final List<String> paths = new CopyOnWriteArrayList<>();

        Loopback(String applet) throws IOException {
            media = new ServerSocket(0, 1, LOOPBACK);
            http = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
            http.createContext("/", exchange -> {
                try (exchange) {
                    String path = exchange.getRequestURI().toString();
                    paths.add(path);
                    String cookie = exchange.getRequestHeaders().getFirst("Cookie");
                    String text = "";
                    int status = 200;
                    switch (path) {
                        case "/": text = "sessionkey=\"loopback\"; sessionindex=\"1\";"; break;
                        case "/index.htm":
                            if ("hp-iLO-Login=1:dGVzdA==:dGVzdA==:loopback".equals(cookie)) {
                                exchange.getResponseHeaders().set("Set-Cookie", "hp-iLO-Session=loopback");
                            } else {
                                status = 403;
                            }
                            break;
                        case "/vtd028.htm":
                            text = String.format(java.util.Locale.ROOT, applet, media.getLocalPort());
                            // Fall through: both endpoints require the session cookie.
                        case "/logout.htm":
                            if (!"hp-iLO-Session=loopback".equals(cookie)) {
                                status = 403;
                            }
                            break;
                        default: status = 404;
                    }
                    byte[] body = text.getBytes(StandardCharsets.US_ASCII);
                    exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
                    if (body.length != 0) {
                        exchange.getResponseBody().write(body);
                    }
                }
            });
            http.start();
        }

        FutureTask<Void> serve(Peer peer) {
            FutureTask<Void> task = new FutureTask<>(() -> {
                try (Socket s = media.accept()) {
                    s.setSoTimeout(5000);
                    return peer.run(s);
                }
            });
            Thread worker = new Thread(task, "fake-ilo2-media");
            worker.setDaemon(true);
            worker.start();
            return task;
        }

        @Override public String host() { return "localhost"; }
        @Override public String user() { return "test"; }
        @Override public String password() { return "test"; }
        @Override public Generation generation() { return Generation.ILO2; }
        @Override public CertificatePin pin() { throw new UnsupportedOperationException(); }
        @Override public Socket openTcp(int port, int timeoutMs) throws IOException {
            assertEquals(media.getLocalPort(), port);
            return new Socket(LOOPBACK, port);
        }
        @Override public Socket openTls(int port, int timeoutMs) { throw new UnsupportedOperationException(); }
        @Override public HttpWire.Opener httpsOpener() { return () -> new Socket(LOOPBACK, http.getAddress().getPort()); }
        @Override public WebSession newWebSession() throws IOException {
            return new Ilo2Web(httpsOpener(), host(), user(), password()).login();
        }
        @Override public void close() throws IOException {
            http.stop(0);
            media.close();
        }
    }
}
