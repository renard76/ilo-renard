package eu.lerenard.ilo.core.integration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.ribcl.HttpRibclTransport;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.ribcl.RawRibclTransport;
import eu.lerenard.ilo.core.ribcl.RibclClient;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import eu.lerenard.ilo.core.web.Ilo2Web;
import eu.lerenard.ilo.core.web.Ilo3Web;
import eu.lerenard.ilo.core.web.Lo100Web;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

/** End-to-end protocol regressions against loopback-only fake BMCs; no legacy TLS is involved. */
public class FakeControllersIntegrationTest {
    private static final String USER = "integration-user";
    private static final String PASSWORD = "integration-password";
    private static final String ILO2_KEY = "0123456789abcdef0123456789abcdef01234567";

    private static final class Request {
        final String method;
        final String path;
        final Map<String, String> headers;
        final byte[] body;

        Request(String method, String path, Map<String, String> headers, byte[] body) {
            this.method = method;
            this.path = path;
            this.headers = headers;
            this.body = body;
        }

        String header(String name) { return headers.get(name.toLowerCase(Locale.ROOT)); }
        String text() { return new String(body, StandardCharsets.UTF_8); }
    }

    private interface Handler { byte[] answer(Request request) throws Exception; }

    /** One request per accepted connection, like HttpWire's Connection: close transport. */
    private static final class HttpServer implements Closeable {
        final ServerSocket listener;
        final Handler handler;
        final List<Request> requests = Collections.synchronizedList(new ArrayList<Request>());
        final Thread worker;
        volatile IOException failure;

        HttpServer(Handler handler) throws IOException {
            this.handler = handler;
            listener = new ServerSocket(0, 20, InetAddress.getLoopbackAddress());
            worker = new Thread(() -> {
                while (!listener.isClosed()) {
                    try (Socket socket = listener.accept()) {
                        socket.setSoTimeout(2000);
                        Request request = readRequest(socket.getInputStream());
                        requests.add(request);
                        byte[] response = handler.answer(request);
                        socket.getOutputStream().write(response);
                        socket.getOutputStream().flush();
                    } catch (IOException e) {
                        if (!listener.isClosed()) failure = e;
                    } catch (Exception e) {
                        failure = new IOException("Fake HTTP handler failed", e);
                    }
                }
            }, "fake-bmc-http");
            worker.setDaemon(true);
            worker.start();
        }

        HttpWire.Opener opener() {
            return () -> {
                Socket socket = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
                socket.setSoTimeout(1200);
                return socket;
            };
        }

        String host() { return "127.0.0.1:" + listener.getLocalPort(); }

        @Override public void close() throws IOException {
            listener.close();
            try { worker.join(1500); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            if (failure != null) throw failure;
        }
    }

    private static Request readRequest(InputStream in) throws IOException {
        String head = readHead(in);
        String[] lines = head.split("\\r\\n");
        String[] first = lines[0].split(" ", 3);
        Map<String, String> headers = new HashMap<>();
        int length = 0;
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0) {
                String key = lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String value = lines[i].substring(colon + 1).trim();
                headers.put(key, value);
                if (key.equals("content-length")) length = Integer.parseInt(value);
            }
        }
        byte[] body = readExactly(in, length);
        return new Request(first[0], first[1], headers, body);
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int state = 0;
        while (state < 4) {
            int b = in.read();
            if (b < 0) throw new IOException("Client closed before HTTP headers");
            out.write(b);
            state = (state == 0 && b == '\r') ? 1
                    : (state == 1 && b == '\n') ? 2
                    : (state == 2 && b == '\r') ? 3
                    : (state == 3 && b == '\n') ? 4 : (b == '\r' ? 1 : 0);
        }
        return new String(out.toByteArray(), StandardCharsets.ISO_8859_1).trim();
    }

    private static byte[] readExactly(InputStream in, int len) throws IOException {
        byte[] body = new byte[len];
        int offset = 0;
        while (offset < len) {
            int n = in.read(body, offset, len - offset);
            if (n < 0) throw new IOException("Truncated request body");
            offset += n;
        }
        return body;
    }

    private static byte[] fixed(int code, String reason, String body, String... extraHeaders) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        StringBuilder h = new StringBuilder("HTTP/1.1 ").append(code).append(' ').append(reason)
                .append("\r\nContent-Length: ").append(bytes.length).append("\r\nConnection: close\r\n");
        for (int i = 0; i < extraHeaders.length; i += 2) h.append(extraHeaders[i]).append(": ").append(extraHeaders[i + 1]).append("\r\n");
        h.append("\r\n");
        byte[] prefix = h.toString().getBytes(StandardCharsets.ISO_8859_1);
        byte[] result = new byte[prefix.length + bytes.length];
        System.arraycopy(prefix, 0, result, 0, prefix.length);
        System.arraycopy(bytes, 0, result, prefix.length, bytes.length);
        return result;
    }

    private static byte[] chunked(String body) {
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        String prefix = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n"
                + Integer.toHexString(data.length) + "\r\n";
        byte[] a = prefix.getBytes(StandardCharsets.ISO_8859_1);
        byte[] end = "\r\n0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
        byte[] result = new byte[a.length + data.length + end.length];
        System.arraycopy(a, 0, result, 0, a.length);
        System.arraycopy(data, 0, result, a.length, data.length);
        System.arraycopy(end, 0, result, a.length + data.length, end.length);
        return result;
    }

    private static String fixture(String path) throws IOException {
        try (InputStream in = FakeControllersIntegrationTest.class.getResourceAsStream(path)) {
            if (in == null) throw new IOException("Missing test fixture " + path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @Test(timeout = 5000)
    public void ilo3LoginReadsPowerAndHealthFromChunkedRibclThenLogsOutOnce() throws Exception {
        AtomicInteger logout = new AtomicInteger();
        String power = fixture("/fixtures/ilo3/get_host_power_status.xml");
        String health = fixture("/fixtures/ilo3/get_embedded_health.xml");
        try (HttpServer server = new HttpServer(r -> {
            if (r.path.equals("/json/login_session") && r.text().contains("\"method\":\"logout\"")) {
                logout.incrementAndGet();
                return fixed(200, "OK", "{}");
            }
            if (r.path.equals("/json/login_session")) {
                assertTrue(r.text().contains("\"method\":\"login\""));
                return fixed(200, "OK", "{\"session_key\":\"local-key\"}", "Set-Cookie", "sessionKey=local-key; Path=/");
            }
            if (r.path.equals("/ribcl")) {
                String xml = r.text();
                assertTrue(xml.startsWith("<?xml version=\"1.0\"?>\r\n"));
                return chunked(xml.contains("GET_EMBEDDED_HEALTH") ? health : power);
            }
            return fixed(404, "Not Found", "");
        })) {
            // Directly inject the cleartext local opener into both production protocol clients.
            Ilo3Web web = new Ilo3Web(server.opener(), server.host(), USER, PASSWORD).login();
            try {
                RibclClient ribcl = new RibclClient(new HttpRibclTransport(server.opener(), server.host()), USER, PASSWORD);
                RibclResult p = ribcl.call("<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>");
                assertTrue(p.ok());
                assertEquals("ON", p.first("GET_HOST_POWER").getAttribute("HOST_POWER"));
                RibclResult h = ribcl.call("<SERVER_INFO MODE=\"read\"><GET_EMBEDDED_HEALTH/></SERVER_INFO>");
                assertTrue(h.ok());
                assertNotNull(h.first("GET_EMBEDDED_HEALTH_DATA"));
                assertFalse(h.first("GET_EMBEDDED_HEALTH_DATA").getElementsByTagName("FAN").getLength() == 0);
            } finally { web.close(); }
            assertEquals(1, logout.get());
            int ribclPosts = 0;
            for (Request r : server.requests) if (r.path.equals("/ribcl")) ribclPosts++;
            assertEquals(2, ribclPosts);
        }
    }

    @Test(timeout = 5000)
    public void ilo2RawRibclCycleAndSessionPoolExhaustionAreReported() throws Exception {
        AtomicInteger rawCalls = new AtomicInteger();
        try (ServerSocket raw = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
             HttpServer webServer = new HttpServer(r -> {
                 if (r.path.equals("/")) return fixed(200, "OK", "sessionkey=\"" + ILO2_KEY + "\"; sessionindex=\"00000002\"");
                 if (r.path.equals("/index.htm")) return fixed(200, "OK", "ok", "Set-Cookie", "hp-iLO-Session=local-session; Path=/");
                 if (r.path.equals("/logout.htm")) return fixed(200, "OK", "logged out");
                 return fixed(404, "Not Found", "");
             })) {
            Thread worker = new Thread(() -> {
                try (Socket socket = raw.accept()) {
                    socket.setSoTimeout(1500);
                    String xml = readUntil(socket.getInputStream(), "</RIBCL>");
                    assertTrue(xml.startsWith("<?xml version=\"1.0\"?>\r\n"));
                    assertTrue(xml.contains("GET_SERVER_NAME"));
                    rawCalls.incrementAndGet();
                    String reply = "<?xml version=\"1.0\"?><RIBCL><RESPONSE STATUS=\"0x0000\" MESSAGE='No error'/><GET_SERVER_NAME NAME=\"Fake iLO 2\"/></RIBCL>";
                    socket.getOutputStream().write(reply.getBytes(StandardCharsets.UTF_8));
                    socket.getOutputStream().flush();
                } catch (Exception e) { throw new RuntimeException(e); }
            }, "fake-ilo2-raw");
            worker.setDaemon(true);
            worker.start();
            Ilo2Web web = new Ilo2Web(webServer.opener(), webServer.host(), USER, PASSWORD).login();
            assertEquals("hp-iLO-Session=local-session", web.cookieHeader());
            RibclResult result = new RibclClient(new RawRibclTransport(() -> {
                Socket s = new Socket(InetAddress.getLoopbackAddress(), raw.getLocalPort()); s.setSoTimeout(1200); return s;
            }), USER, PASSWORD).call("<SERVER_INFO MODE=\"read\"><GET_SERVER_NAME/></SERVER_INFO>");
            assertTrue(result.ok());
            assertEquals("Fake iLO 2", result.first("GET_SERVER_NAME").getAttribute("NAME"));
            web.close();
            web.close();
            worker.join(1500);
            assertEquals(1, rawCalls.get());
            int logouts = 0;
            for (Request r : webServer.requests) if (r.path.equals("/logout.htm")) logouts++;
            assertEquals(1, logouts);

            try (HttpServer exhausted = new HttpServer(r -> fixed(200, "OK",
                    "sessionkey=\"NONEAVAILABLE\"; sessionindex=\"00000002\""))) {
                try { new Ilo2Web(exhausted.opener(), exhausted.host(), USER, PASSWORD).login(); fail("expected exhaustion"); }
                catch (IloException e) { assertTrue(e.getMessage(), e.getMessage().contains("sessions")); }
            }
        }
    }

    private static String readUntil(InputStream in, String ending) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] needle = ending.getBytes(StandardCharsets.UTF_8);
        int matched = 0;
        while (matched < needle.length) {
            int b = in.read();
            if (b < 0) throw new IOException("RIBCL request ended early");
            out.write(b);
            matched = b == needle[matched] ? matched + 1 : (b == needle[0] ? 1 : 0);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    @Test(timeout = 5000)
    public void lo100DigestIsVerifiedAndKvmParamsAreExtractedAndRepeated401IsClear() throws Exception {
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger nonce = new AtomicInteger();
        String page = "<APPLET><PARAM NAME=\"httpdata\" VALUE=\"a1b2c3\"><PARAM NAME=\"username\" VALUE=\"local\">"
                + "<PARAM NAME=\"NonSecure_KVMPort\" VALUE=\"8080\"><PARAM NAME=\"port\" VALUE=\"5901\"></APPLET>";
        try (HttpServer server = new HttpServer(r -> {
            String auth = r.header("authorization");
            if (auth == null) return fixed(401, "Unauthorized", "", "WWW-Authenticate",
                    "Digest realm=\"fake-realm\", qop=\"auth\", nonce=\"n1\"");
            Map<String, String> f = digestFields(auth);
            String expected = digest("MD5", USER + ":fake-realm:" + PASSWORD);
            expected = digest("MD5", expected + ":" + f.get("nonce") + ":" + f.get("nc") + ":" + f.get("cnonce") + ":auth:" + digest("MD5", r.method + ":" + f.get("uri")));
            if ("n1".equals(f.get("nonce")) && expected.equals(f.get("response"))) {
                accepted.incrementAndGet();
                return fixed(200, "OK", page);
            }
            nonce.incrementAndGet();
            return fixed(401, "Unauthorized", "", "WWW-Authenticate", "Digest realm=\"fake-realm\", qop=\"auth\", nonce=\"n1\"");
        })) {
            Lo100Web web = new Lo100Web(server.opener(), server.host(), USER, PASSWORD);
            Lo100Web.KvmParams params = web.kvmParams();
            assertEquals("a1b2c3", params.httpData);
            assertEquals(8080, params.kvmPort);
            assertEquals(5901, params.storagePort);
            assertEquals(1, accepted.get());
            Lo100Web rejected = new Lo100Web(server.opener(), server.host(), USER, "wrong-password");
            try { rejected.kvmParams(); fail("expected 401 authentication failure"); }
            catch (IloException e) { assertTrue(e.getMessage(), e.getMessage().contains("Authentification")); }
            assertTrue(nonce.get() > 0);
        }
    }

    private static Map<String, String> digestFields(String auth) {
        Map<String, String> result = new HashMap<>();
        Matcher m = Pattern.compile("([A-Za-z0-9_-]+)=(?:\"([^\"]*)\"|([^, ]+))").matcher(auth.substring(7));
        while (m.find()) result.put(m.group(1).toLowerCase(Locale.ROOT), m.group(2) != null ? m.group(2) : m.group(3));
        return result;
    }

    private static String digest(String algorithm, String value) throws Exception {
        StringBuilder b = new StringBuilder();
        for (byte x : MessageDigest.getInstance(algorithm).digest(value.getBytes(StandardCharsets.ISO_8859_1)))
            b.append(String.format(Locale.ROOT, "%02x", x & 255));
        return b.toString();
    }

    @Test(timeout = 5000)
    public void truncatedChunkedResponseFailsWithIOExceptionInsteadOfHanging() throws Exception {
        try (HttpServer server = new HttpServer(r -> {
            byte[] h = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n40\r\n<RIBCL><RESPONSE STATUS=\"0x0000\"/>".getBytes(StandardCharsets.ISO_8859_1);
            return h;
        })) {
            try {
                new HttpRibclTransport(server.opener(), server.host()).exchange("<RIBCL/>");
                fail("truncated response should not parse");
            } catch (IOException expected) {
                assertNotNull(expected.getMessage());
            }
        }
    }
}
