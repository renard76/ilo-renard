package eu.lerenard.ilo.core.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

public class Lo100WebTest {
    private static final String PAGE = "<html><APPLET CODE=\"x\"><PARAM NAME=\"NonSecure_KVMPort\" VALUE=\"8080\"> "
            + "<PARAM NAME=\"sessiontype\" VALUE=\"kvm\" ><PARAM NAME=\"port\" VALUE=\"5901\" > "
            + "<PARAM NAME=\"ipaddress\" VALUE=\"192.0.2.9\" > <PARAM NAME=\"sessiontype\" VALUE=\"kvmssl\" >"
            + "<PARAM NAME=\"httpdata\" VALUE=\"A190BB0019C13015E9E9E61EA304426E\" > "
            + "<PARAM NAME=\"username\" VALUE=\"admin\" ></APPLET></html>";

    private static String md5(String s) throws Exception {
        StringBuilder b = new StringBuilder();
        for (byte x : MessageDigest.getInstance("MD5").digest(s.getBytes("ISO-8859-1"))) {
            b.append(String.format("%02x", x));
        }
        return b.toString();
    }

    private static Map<String, String> fields(String header) {
        Map<String, String> m = new HashMap<>();
        Matcher mt = Pattern.compile("(\\w+)=(\"([^\"]*)\"|[^,\\s]*)").matcher(header.substring(7));
        while (mt.find()) {
            m.put(mt.group(1), mt.group(3) != null ? mt.group(3) : mt.group(2));
        }
        return m;
    }

    /** Serveur Digest : valide la réponse par un calcul indépendant de l'implémentation testée. */
    private static FakeHttpServer server(String password, AtomicInteger nonceCounter) throws IOException {
        return new FakeHttpServer(r -> {
            String nonce = "n" + nonceCounter.get();
            String auth = r.header("authorization");
            if (auth != null && auth.startsWith("Digest ")) {
                Map<String, String> f = fields(auth);
                try {
                    String ha1 = md5(f.get("username") + ":192.0.2.9:" + password);
                    String ha2 = md5(r.method + ":" + f.get("uri"));
                    String expect = md5(ha1 + ":" + nonce + ":" + f.get("nc") + ":" + f.get("cnonce") + ":auth:" + ha2);
                    if (f.get("nonce").equals(nonce) && f.get("uri").equals(r.path) && expect.equals(f.get("response"))) {
                        return FakeHttpServer.ok(PAGE);
                    }
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
            return "HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Digest realm=\"192.0.2.9\",  qop=\"auth\", nonce=\""
                    + nonce + "\"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
        });
    }

    @Test
    public void digestMatchesTheRfc2617Example() throws Exception {
        assertEquals("6629fae49393a05397450978507c4ef1", Lo100Web.digestResponse("Mufasa", "Circle Of Life",
                "testrealm@host.com", "GET", "/dir/index.html", "dcd98b7102dd2f0e8b11d0f600bfb0c093", "00000001",
                "0a4f113b", "auth", false));
    }

    @Test
    public void answersTheChallengeThenReusesTheNonceWithAnIncreasingCounter() throws Exception {
        try (FakeHttpServer srv = server("secret", new AtomicInteger(751))) {
            Lo100Web w = new Lo100Web(srv.opener(), "h", "admin", "secret");
            assertEquals(200, w.get("/kvms.html").status);
            assertEquals(2, srv.requests.size()); // sans en-tête puis authentifiée
            assertEquals(200, w.get("/kvms.html").status);
            assertEquals(3, srv.requests.size()); // défi réutilisé
            assertTrue(srv.requests.get(1).header("authorization").contains("nc=00000001"));
            assertTrue(srv.requests.get(2).header("authorization").contains("nc=00000002"));
        }
    }

    @Test
    public void staleNonceIsRefreshedOnce() throws Exception {
        AtomicInteger nonce = new AtomicInteger(1);
        try (FakeHttpServer srv = server("secret", nonce)) {
            Lo100Web w = new Lo100Web(srv.opener(), "h", "admin", "secret");
            assertEquals(200, w.get("/kvms.html").status);
            nonce.incrementAndGet();
            assertEquals(200, w.get("/kvms.html").status);
            assertTrue(srv.requests.get(srv.requests.size() - 1).header("authorization").contains("nc=00000001"));
        }
    }

    @Test
    public void wrongPasswordIsRejectedWithAClearError() throws Exception {
        try (FakeHttpServer srv = server("secret", new AtomicInteger(1))) {
            Lo100Web w = new Lo100Web(srv.opener(), "h", "admin", "nope");
            assertEquals(401, w.get("/kvms.html").status);
            try {
                w.kvmParams();
                fail();
            } catch (IloException e) {
                assertTrue(e.getMessage().contains("Authentification"));
            }
        }
    }

    @Test
    public void kvmParamsKeepTheFirstValueOfEachParameter() throws Exception {
        try (FakeHttpServer srv = server("secret", new AtomicInteger(1))) {
            Lo100Web.KvmParams p = new Lo100Web(srv.opener(), "h", "admin", "secret").kvmParams();
            assertEquals("kvm", p.sessionType);
            assertEquals(8080, p.kvmPort);
            assertEquals(5901, p.storagePort);
            assertEquals("192.0.2.9", p.ipAddress);
            assertEquals("admin", p.userName);
            assertEquals("A190BB0019C13015E9E9E61EA304426E", p.httpData);
        }
    }

    @Test
    public void pageWithoutConsoleIsReported() throws Exception {
        try {
            Lo100Web.parseKvmParams("<html>Virtual KVM not licensed</html>");
            fail();
        } catch (IloException e) {
            assertNotNull(e.getMessage());
        }
    }

    @Test
    public void getIsRetriedWhenTheBmcDropsTheConnection() throws Exception {
        try (FakeHttpServer srv = server("secret", new AtomicInteger(1))) {
            AtomicInteger fails = new AtomicInteger(3);
            HttpWire.Opener flaky = () -> {
                if (fails.getAndDecrement() > 0) {
                    throw new java.net.SocketException("Connection reset");
                }
                return srv.opener().open();
            };
            Lo100Web w = new Lo100Web(flaky, "h", "admin", "secret");
            w.retryPauseMs = 1;
            assertEquals(200, w.get("/kvms.html").status);
        }
    }

    @Test
    public void persistentFailureIsReportedAfterTheRetries() throws Exception {
        Lo100Web w = new Lo100Web(() -> {
            throw new java.net.SocketException("Connection reset");
        }, "h", "admin", "secret");
        w.retryPauseMs = 1;
        try {
            w.get("/kvms.html");
            fail();
        } catch (IOException e) {
            assertTrue(e.getMessage().toLowerCase(Locale.ROOT).contains("reset"));
        }
    }
}
