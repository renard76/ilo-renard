package eu.lerenard.ilo.core.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.Test;

public class Ilo2WebTest {
    private static final String KEY = "0123456789abcdef0123456789abcdef01234567";

    private static String loginPage(String key) {
        return "<html><script>\n var sessionkey=\"" + key + "\";\n var sessionindex=\"00000002\";\n</script></html>";
    }

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void loginBuildsTheLoginCookieAndKeepsTheSessionCookie() throws IOException {
        String expected = "hp-iLO-Login=00000002:" + b64("thib") + ":" + b64("p:ss&\u00e9") + ":" + KEY;
        try (FakeHttpServer srv = new FakeHttpServer(r -> {
            if (r.path.equals("/")) {
                return FakeHttpServer.ok(loginPage(KEY));
            }
            if (r.path.equals("/index.htm") && expected.equals(r.header("cookie"))) {
                return FakeHttpServer.ok("<html/>", "Set-Cookie: hp-iLO-Login=; Expires=Sun, 01 Jan 1990 12:00:00 GMT",
                        "Set-Cookie: hp-iLO-Session=SESS42; Path=/; Secure");
            }
            return FakeHttpServer.ok("login");
        })) {
            Ilo2Web w = new Ilo2Web(srv.opener(), "h", "thib", "p:ss&\u00e9").login();
            assertEquals("hp-iLO-Session=SESS42", w.cookieHeader());
            assertEquals(KEY, w.sessionKey());
            HttpWire.Response r = w.get("/xmldata?item=all");
            assertEquals(200, r.status);
            FakeHttpServer.Request last = srv.requests.get(srv.requests.size() - 1);
            assertEquals("/xmldata?item=all", last.path);
            assertEquals("hp-iLO-Session=SESS42", last.header("cookie"));
            w.close();
        }
    }

    @Test
    public void closeLogsOutExactlyOnceAndSessionIsUnusableAfterwards() throws IOException {
        try (FakeHttpServer srv = new FakeHttpServer(r -> {
            if (r.path.equals("/")) {
                return FakeHttpServer.ok(loginPage(KEY));
            }
            if (r.path.equals("/index.htm")) {
                return FakeHttpServer.ok("", "Set-Cookie: hp-iLO-Session=S1; Path=/");
            }
            return FakeHttpServer.ok("bye");
        })) {
            Ilo2Web w = new Ilo2Web(srv.opener(), "h", "u", "p").login();
            w.close();
            w.close();
            int logouts = 0;
            for (FakeHttpServer.Request r : srv.requests) {
                if (r.path.equals("/logout.htm")) {
                    logouts++;
                    assertEquals("hp-iLO-Session=S1", r.header("cookie"));
                }
            }
            assertEquals(1, logouts);
            assertNull(w.cookieHeader());
            assertNull(w.sessionKey());
            try {
                w.get("/");
                fail();
            } catch (IloException expected) {
                assertTrue(expected.getMessage().contains("fermée"));
            }
        }
    }

    @Test
    public void exhaustedSessionPoolIsReportedAsSuch() throws IOException {
        try (FakeHttpServer srv = new FakeHttpServer(r -> FakeHttpServer.ok(loginPage("NONEAVAILABLE")))) {
            try {
                new Ilo2Web(srv.opener(), "h", "u", "p").login();
                fail();
            } catch (IloException e) {
                assertTrue(e.getMessage().contains("épuisée"));
            }
            assertEquals(1, srv.requests.size());
        }
    }

    @Test
    public void rejectedCredentialsLeaveNoSession() throws IOException {
        try (FakeHttpServer srv = new FakeHttpServer(r -> r.path.equals("/")
                ? FakeHttpServer.ok(loginPage(KEY))
                : FakeHttpServer.ok("login page", "Set-Cookie: hp-iLO-Login=; Expires=Sun, 01 Jan 1990 12:00:00 GMT"))) {
            Ilo2Web w = new Ilo2Web(srv.opener(), "h", "u", "bad");
            try {
                w.login();
                fail();
            } catch (IloException e) {
                assertTrue(e.getMessage().contains("refusée"));
            }
            assertNull(w.cookieHeader());
            w.close();
            assertEquals(2, srv.requests.size());
        }
    }

    @Test
    public void loginPageWithoutKeyIsAnError() throws IOException {
        try (FakeHttpServer srv = new FakeHttpServer(r -> FakeHttpServer.ok("<html>autre chose</html>"))) {
            try {
                new Ilo2Web(srv.opener(), "h", "u", "p").login();
                fail();
            } catch (IloException e) {
                assertTrue(e.getMessage().contains("introuvable"));
            }
        }
    }
}
