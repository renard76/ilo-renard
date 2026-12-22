package eu.lerenard.ilo.core.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.Detect;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.lo100.Event;
import eu.lerenard.ilo.core.lo100.Lo100Status;
import eu.lerenard.ilo.core.lo100.SensorReading;
import java.io.IOException;
import java.util.List;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Lectures IPMI du LO100 (lecture seule : état du châssis, SDR, SEL). Nécessite {@code ILO_LIVE=1},
 * {@code LO100_HOST} et les identifiants dans {@code LO100_USER}/{@code LO100_PASSWORD} (à défaut
 * {@code ILO_USER}/{@code ILO_PASSWORD}) ; jamais écrits dans un fichier. Aucune commande de contrôle.
 */
public class LiveLo100Test {
    private static String host;
    private static String user;
    private static String password;

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        if ((v == null || v.isEmpty()) && fallback != null) {
            v = System.getenv(fallback);
        }
        return v == null || v.isEmpty() ? null : v;
    }

    @BeforeClass
    public static void gate() {
        Assume.assumeTrue("ILO_LIVE != 1 : tests en direct ignorés", LiveSupport.enabled());
        host = env("LO100_HOST", null);
        user = env("LO100_USER", "ILO_USER");
        password = env("LO100_PASSWORD", "ILO_PASSWORD");
        Assume.assumeTrue("LO100_HOST / identifiants non définis", host != null && user != null && password != null);
    }

    private static IloServer server() {
        IloServer s = new IloServer();
        s.id = "lo100";
        s.name = "LO100";
        s.host = host;
        s.user = user;
        s.password = password;
        s.generation = Generation.LO100;
        return s;
    }

    @Test
    public void detectsLo100WithoutTlsOrRibcl() throws IOException {
        Detect.Result r = Detect.probe(host);
        assertEquals(Generation.LO100, r.generation);
        assertNotNull(r.firmware);
    }

    @Test
    public void powerStateIsReadable() throws IOException {
        System.out.println("LO100 " + host + " : alimentation " + (Lo100Status.powerOn(server()) ? "ON" : "OFF"));
    }

    @Test
    public void sensorsAreListed() throws IOException {
        List<SensorReading> sensors = Lo100Status.readSensors(server());
        assertFalse(sensors.isEmpty());
        boolean analog = false;
        for (SensorReading s : sensors) {
            assertNotNull(s.name());
            assertNotNull(s.type());
            assertNotNull(s.status());
            analog |= s.value() != null;
        }
        System.out.println("LO100 : " + sensors.size() + " capteurs");
        assertTrue(analog);
    }

    @Test
    public void eventsAreListed() throws IOException {
        List<Event> events = Lo100Status.readEvents(server());
        System.out.println("LO100 : " + events.size() + " événements");
        for (Event e : events) {
            assertTrue(e.id() > 0);
            assertNotNull(e.description());
        }
    }
}
