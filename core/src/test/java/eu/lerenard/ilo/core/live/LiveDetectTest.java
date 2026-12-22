package eu.lerenard.ilo.core.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.Detect;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.IloSessions;
import eu.lerenard.ilo.core.web.Ilo2Web;
import eu.lerenard.ilo.core.web.Ilo3Web;
import eu.lerenard.ilo.core.web.RcInfo;
import java.io.IOException;
import org.junit.Test;

public class LiveDetectTest extends LiveBase {
    private static final int LOGIN_ROUNDS = 4;

    @Test
    public void probeIlo2() throws IOException {
        Detect.Result r = Detect.probe(LiveSupport.host(Generation.ILO2));
        assertEquals(Generation.ILO2, r.generation);
        assertEquals("ProLiant ML350 G6", r.model);
        assertEquals("2.33", r.firmware);
    }

    @Test
    public void probeIlo3() throws IOException {
        Detect.Result r = Detect.probe(LiveSupport.host(Generation.ILO3));
        assertEquals(Generation.ILO3, r.generation);
        assertEquals("ProLiant ML110 G7", r.model);
        assertEquals("1.94", r.firmware);
    }

    /** Chaque tour ouvre puis ferme une session web : une fuite épuiserait la réserve de l'iLO 2. */
    @Test
    public void ilo2WebLoginLogoutRepeatedlyWithoutLeakingSessions() throws IOException {
        IloServer s = LiveSupport.server(Generation.ILO2);
        for (int i = 0; i < LOGIN_ROUNDS; i++) {
            Ilo2Web w = new Ilo2Web(LiveSupport.opener(Generation.ILO2), s.host, s.user, s.password);
            try {
                w.login();
                assertTrue(w.cookieHeader().startsWith("hp-iLO-Session="));
                assertEquals(40, w.sessionKey().length());
                assertEquals(200, w.get("/xmldata?item=all").status);
            } finally {
                w.close();
            }
            assertNull(w.cookieHeader());
        }
    }

    @Test
    public void ilo3WebLoginLogoutRepeatedlyAndRcInfo() throws IOException {
        IloServer s = LiveSupport.server(Generation.ILO3);
        for (int i = 0; i < LOGIN_ROUNDS; i++) {
            Ilo3Web w = new Ilo3Web(LiveSupport.opener(Generation.ILO3), s.host, s.user, s.password);
            try {
                w.login();
                if (i == 0) {
                    RcInfo rc = w.rcInfo();
                    assertEquals(17990, rc.rcPort);
                    assertEquals(17988, rc.vmPort);
                    assertEquals("1.1", rc.protocolVersion);
                    assertTrue(rc.hasFeature("ENCRYPT_KEY"));
                    assertEquals(32, rc.encKey.length());
                    assertTrue(w.overview().contains("\"product_name\":\"ProLiant ML110 G7\""));
                }
                assertEquals(200, w.get("/json/overview").status);
            } finally {
                w.close();
            }
            // la clé est bien invalidée côté iLO : un nouvel appel ne peut plus réutiliser la session fermée
            assertNull(w.sessionKey());
        }
    }

    @Test
    public void sessionWebGetOnBothGenerationsThenSecondSessionImmediately() throws IOException {
        for (Generation g : Generation.ilos()) {
            String path = g == Generation.ILO2 ? "/xmldata?item=all" : "/json/overview";
            String expectedModel = g == Generation.ILO2 ? "ProLiant ML350 G6" : "ProLiant ML110 G7";
            for (int i = 0; i < 2; i++) {
                IloSession s = IloSessions.open(LiveSupport.server(g), null);
                try {
                    assertTrue(g + " tour " + i, s.webGet(path).contains(expectedModel));
                } finally {
                    s.close();
                }
            }
        }
    }
}
