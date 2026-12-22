package eu.lerenard.ilo.core.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.IloException;
import java.io.IOException;
import org.junit.Test;

public class Ilo3WebTest {
    private static final String KEY = "00112233445566778899aabbccddeeff";
    private static final String RC_INFO = "{\"enc_key\":\"5B4a13C7A2164Ea2FcD3F0FafE3ec496\",\"enc_type\":0,\"rc_port\":17990,"
            + "\"vm_key\":\"5B4a13C7A2164Ea2FcD3F0FafE3ec496\",\"vm_port\":17988,\"protocol_version\":\"1.1\","
            + "\"optional_features\":\"ENCRYPT_KEY;ENCRYPT_VMKEY\",\"server_name\":\"ml110-G7\",\"blade\":0}";

    private static FakeHttpServer server() throws IOException {
        return new FakeHttpServer(r -> {
            if (r.path.equals("/json/login_session")) {
                if (r.body.contains("\"method\":\"login\"")) {
                    return r.body.contains("\"password\":\"bad\"")
                            ? FakeHttpServer.status(401, "{}")
                            : FakeHttpServer.ok("{\"session_key\":\"" + KEY + "\",\"user_name\":\"thib\"}",
                                    "Set-Cookie: sessionKey=" + KEY + "; path=/");
                }
                return FakeHttpServer.ok("", "Set-Cookie: sessionKey=; path=/");
            }
            if (!("sessionKey=" + KEY).equals(r.header("cookie"))) {
                return FakeHttpServer.status(403, "{\"message\":\"JS_ERR_LOST_SESSION\"}");
            }
            if (r.path.equals("/json/rc_info")) {
                return FakeHttpServer.ok(RC_INFO);
            }
            if (r.path.equals("/json/overview")) {
                return FakeHttpServer.ok("{\"power\":\"OFF\"}");
            }
            return FakeHttpServer.status(404, "");
        });
    }

    @Test
    public void loginSendsEscapedCredentialsAndExposesTheKeyAsCookie() throws IOException {
        try (FakeHttpServer srv = server()) {
            Ilo3Web w = new Ilo3Web(srv.opener(), "h", "th\"ib", "pa\\ss%76").login();
            FakeHttpServer.Request login = srv.requests.get(0);
            assertEquals("POST", login.method);
            assertEquals("application/json", login.header("content-type"));
            assertEquals("{\"method\":\"login\",\"user_login\":\"th\\\"ib\",\"password\":\"pa\\\\ss%76\"}", login.body);
            assertEquals(KEY, w.sessionKey());
            assertEquals("sessionKey=" + KEY, w.cookieHeader());
            assertEquals("{\"power\":\"OFF\"}", w.overview());
            w.close();
        }
    }

    @Test
    public void rcInfoIsParsed() throws IOException {
        try (FakeHttpServer srv = server()) {
            Ilo3Web w = new Ilo3Web(srv.opener(), "h", "u", "p").login();
            RcInfo rc = w.rcInfo();
            assertEquals(17990, rc.rcPort);
            assertEquals(17988, rc.vmPort);
            assertEquals(0, rc.encType);
            assertEquals("5B4a13C7A2164Ea2FcD3F0FafE3ec496", rc.encKey);
            assertEquals("1.1", rc.protocolVersion);
            assertTrue(rc.hasFeature("ENCRYPT_KEY"));
            assertTrue(rc.hasFeature("ENCRYPT_VMKEY"));
            assertFalse(rc.hasFeature("ENCRYPT"));
            assertEquals("ml110-G7", rc.serverName);
            w.close();
        }
    }

    @Test
    public void closeLogsOutWithCookieAndKeyOnceAndIsIdempotent() throws IOException {
        try (FakeHttpServer srv = server()) {
            Ilo3Web w = new Ilo3Web(srv.opener(), "h", "u", "p").login();
            w.close();
            w.close();
            assertEquals(2, srv.requests.size());
            FakeHttpServer.Request out = srv.requests.get(1);
            assertEquals("sessionKey=" + KEY, out.header("cookie"));
            assertEquals("{\"method\":\"logout\",\"session_key\":\"" + KEY + "\"}", out.body);
            assertNull(w.sessionKey());
            try {
                w.get("/json/overview");
                fail();
            } catch (IloException expected) {
                assertTrue(expected.getMessage().contains("fermée"));
            }
        }
    }

    @Test
    public void refusedLoginIsAnErrorAndLeavesNothingToLogOut() throws IOException {
        try (FakeHttpServer srv = server()) {
            Ilo3Web w = new Ilo3Web(srv.opener(), "h", "u", "bad");
            try {
                w.login();
                fail();
            } catch (IloException e) {
                assertTrue(e.getMessage().contains("401"));
            }
            w.close();
            assertEquals(1, srv.requests.size());
        }
    }

    @Test
    public void jsonHelpersHandleEscapesAndMissingKeys() {
        assertEquals("a\"b\\c\nd", Json.string("{\"k\":\"a\\\"b\\\\c\\nd\"}", "k"));
        assertEquals("A", Json.string("{\"k\":\"\\u0041\"}", "k"));
        assertNull(Json.string("{\"k\":1}", "k"));
        assertEquals(7, Json.integer("{\"n\": 7}", "n", -1));
        assertEquals(-1, Json.integer("{\"n\":\"x\"}", "n", -1));
        assertEquals("\\u0001\\\"", Json.escape("\u0001\""));
    }
}
