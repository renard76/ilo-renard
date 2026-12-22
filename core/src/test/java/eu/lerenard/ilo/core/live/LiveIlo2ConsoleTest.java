package eu.lerenard.ilo.core.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.IloSessions;
import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameBuffer;
import eu.lerenard.ilo.core.kvm.FrameSink;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import eu.lerenard.ilo.core.web.Ilo2Web;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Console iLO 2 en direct, hôte éteint ou allumé (lecture seule) : la console atteint l'état « connecté » (le
 * déclencheur {@code ESC [ R} est reçu), le décodeur signale « pas de signal vidéo » ou une taille,
 * puis la fermeture libère la socket et la session web. Le canal console ne transporte aucune commande
 * d'alimentation : seuls la chaîne de connexion, {@code ESC [ ~} (rafraîchir) et les messages de
 * maintien de session sont émis ici.
 */
public class LiveIlo2ConsoleTest {
    private static final long CONNECT_WAIT_S = 90;

    /** Ignoré sans {@code ILO_LIVE=1}. L'hôte peut être éteint ou allumé (lecture seule dans les deux cas). */
    @BeforeClass
    public static void gate() throws Exception {
        Assume.assumeTrue("ILO_LIVE != 1 : tests en direct ignorés", LiveSupport.enabled());
        RibclResult r = LiveSupport.guardedClient(Generation.ILO2)
                .call("<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>");
        System.out.println("HOST_POWER iLO 2 : " + r.first("GET_HOST_POWER").getAttribute("HOST_POWER"));
    }

    /** Enregistre les événements reçus. */
    private static final class Events implements FrameSink {
        final CountDownLatch connected = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);
        final List<String> log = new CopyOnWriteArrayList<>();
        volatile String closedReason = "pas fermée";

        @Override
        public void onConnected() {
            log.add("connected");
            connected.countDown();
        }

        @Override
        public void onResize(int width, int height) {
            log.add("resize " + width + "x" + height);
        }

        @Override
        public void onBlock(int x, int y, int w, int h, int[] argb) {
            log.add("block");
        }

        @Override
        public void onStatus(String field, String text) {
            log.add("status " + field + "=" + text);
        }

        @Override
        public void onSeized() {
            log.add("seized");
        }

        @Override
        public void onClosed(String reasonOrNull) {
            closedReason = reasonOrNull;
            log.add("closed " + reasonOrNull);
            closed.countDown();
        }

        boolean sawNoSignal() {
            return log.contains("status text=No Video") || log.contains("resize 0x0");
        }
    }

    @Test
    public void connectsReportsVideoStateAndClosesCleanly() throws Exception {
        IloServer server = LiveSupport.server(Generation.ILO2);
        IloSession session = IloSessions.open(server, null);
        try {
            Events events = new Events();
            FrameBuffer fb = new FrameBuffer(events);
            ConsoleSession console = session.openConsole(fb, ConsoleMode.NEW);
            try {
                assertTrue("console non connectée : " + events.log,
                        events.connected.await(CONNECT_WAIT_S, TimeUnit.SECONDS));
                assertTrue(console.isOpen());
                // Hôte éteint ou sans signal : l'iLO annonce « pas de signal » (MODE2 à 0×0) ; hôte allumé avec
                // image : une taille puis des blocs.
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                while (!events.sawNoSignal() && !events.log.contains("block") && System.nanoTime() < deadline) {
                    Thread.sleep(250);
                }
                System.out.println("Événements console iLO 2 : " + events.log.subList(0,
                        Math.min(events.log.size(), 30)) + " (" + events.log.size() + " au total)");
                assertTrue("ni 'pas de signal' ni image reçus : " + events.log,
                        events.sawNoSignal() || events.log.contains("block"));
                if (events.sawNoSignal()) {
                    assertEquals(0, fb.width());
                    assertEquals(0, fb.height());
                } else {
                    assertTrue(fb.width() > 0 && fb.height() > 0);
                    assertTrue(fb.copyPixels(new int[fb.width() * fb.height()]));
                }
                console.mouseMove(2, 0); // entrées inoffensives uniquement : jamais de touche
                console.mouseMove(-2, 0);
                console.refresh();
                console.releaseAllKeys();
                Thread.sleep(1500);
                assertTrue(console.isOpen());
            } finally {
                console.close();
            }
            assertFalse(console.isOpen());
            assertTrue("onClosed non reçu", events.closed.await(10, TimeUnit.SECONDS));
            assertNull("fermeture normale attendue", events.closedReason);
        } finally {
            session.close();
        }
        assertWebSessionReleased(server);
    }

    /** Une seconde ouverture réussit : ni console restée occupée, ni session web fuitée. */
    @Test
    public void secondOpenAfterCloseSucceeds() throws Exception {
        IloServer server = LiveSupport.server(Generation.ILO2);
        for (int round = 0; round < 2; round++) {
            IloSession session = IloSessions.open(server, null);
            try {
                Events events = new Events();
                ConsoleSession console = session.openConsole(events, ConsoleMode.NEW);
                try {
                    assertTrue("tour " + round + " : " + events.log,
                            events.connected.await(CONNECT_WAIT_S, TimeUnit.SECONDS));
                } finally {
                    console.close();
                }
                assertNotNull(events);
            } finally {
                session.close();
            }
        }
        assertWebSessionReleased(server);
    }

    private static void assertWebSessionReleased(IloServer s) throws IOException {
        Ilo2Web web = new Ilo2Web(LiveSupport.opener(Generation.ILO2), s.host, s.user, s.password);
        try {
            web.login();
            assertTrue(web.cookieHeader().startsWith("hp-iLO-Session="));
        } finally {
            web.close();
        }
    }
}
