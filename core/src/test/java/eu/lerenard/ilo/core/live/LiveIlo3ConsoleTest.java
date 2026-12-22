package eu.lerenard.ilo.core.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.IloSessions;
import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameSink;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

/**
 * Console iLO 3 en direct (IRC v1, port rc_port), serveur allumé ou éteint, lecture seule : la console atteint
 * l'état « connecté », le canal de commandes remonte l'état d'alimentation, la vidéo décodée donne une taille et
 * des blocs (hôte allumé) ou le statut « pas de signal vidéo » (hôte éteint), puis la fermeture libère les
 * sockets et la session web. Entrées émises : uniquement mouvement de souris et touche Maj ; AUCUNE commande
 * d'alimentation (le canal d'alimentation {@code 00 00 xx 00} n'est jamais écrit par ce code), ni Entrée, ni
 * touche de fonction, ni Ctrl+Alt+Suppr.
 */
public class LiveIlo3ConsoleTest extends LiveBase {
    private static final class Events implements FrameSink {
        final CountDownLatch connected = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);
        final List<String> log = new CopyOnWriteArrayList<>();
        volatile int width;
        volatile int height;
        volatile int blocks;
        volatile int litPixels;
        private int[] fb;
        volatile String closedReason = "pas fermée";

        @Override
        public void onConnected() {
            log.add("connected");
            connected.countDown();
        }

        @Override
        public synchronized void onResize(int w, int h) {
            width = w;
            height = h;
            fb = new int[w * h];
            log.add("resize " + w + "x" + h);
        }

        @Override
        public synchronized void onBlock(int x, int y, int w, int h, int[] argb) {
            blocks++;
            if (fb == null) {
                return;
            }
            for (int r = 0; r < h; r++) {
                System.arraycopy(argb, r * w, fb, (y + r) * width + x, w);
            }
        }

        synchronized int countLit() {
            int n = 0;
            if (fb != null) {
                for (int p : fb) {
                    if ((p & 0xFFFFFF) != 0) {
                        n++;
                    }
                }
            }
            return n;
        }

        @Override
        public void onStatus(String field, String text) {
            String l = "status " + field + "=" + text;
            if (!log.contains(l)) {
                log.add(l);
            }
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
            return log.contains("status video=Pas de signal vidéo");
        }
    }

    private static void openUseAndClose(IloServer server, boolean hostOn) throws Exception {
        IloSession session = IloSessions.open(server, null);
        try {
            Events events = new Events();
            ConsoleSession console = session.openConsole(events, ConsoleMode.NEW);
            try {
                assertTrue("console non connectée : " + events.log, events.connected.await(20, TimeUnit.SECONDS));
                assertTrue(console.isOpen());
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(hostOn ? 30 : 15);
                while (System.nanoTime() < deadline) {
                    boolean ready = hostOn
                            ? events.width > 0 && events.blocks > 0
                            : events.sawNoSignal() || events.width > 0 || events.log.contains("status power=off");
                    if (ready) {
                        break;
                    }
                    Thread.sleep(250);
                }
                // le canal de commandes remonte l'état d'alimentation périodiquement
                long powerDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
                while (hostOn && !events.log.contains("status power=on") && System.nanoTime() < powerDeadline) {
                    Thread.sleep(250);
                }
                // entrées inoffensives uniquement
                console.mouseMove(3, 3);
                console.mouseMove(-3, -3);
                console.keyDown(0xE1); // Maj gauche
                Thread.sleep(100);
                console.keyUp(0xE1);
                console.releaseAllKeys();
                Thread.sleep(1500);
                System.out.println("Événements console iLO 3 : " + events.log + " blocs=" + events.blocks
                        + " pixels non noirs=" + events.countLit());
                assertTrue(console.isOpen());
                if (hostOn) {
                    assertTrue("aucune taille vidéo : " + events.log, events.width >= 640 && events.height >= 400);
                    assertTrue("aucun bloc décodé : " + events.log, events.blocks > 0);
                    assertTrue("l'état d'alimentation doit être 'on'", events.log.contains("status power=on"));
                } else {
                    assertTrue("ni 'pas de signal' ni état éteint reçus : " + events.log,
                            events.sawNoSignal() || events.log.contains("status power=off") || events.width > 0);
                }
            } finally {
                console.close();
            }
            assertFalse(console.isOpen());
            assertTrue("onClosed non reçu", events.closed.await(10, TimeUnit.SECONDS));
            assertNull("fermeture normale attendue", events.closedReason);
        } finally {
            session.close();
        }
    }

    @Test
    public void connectsDecodesVideoAndClosesCleanlyTwice() throws Exception {
        IloServer server = LiveSupport.server(Generation.ILO3);
        String power = LiveSupport.hostPower(Generation.ILO3);
        boolean on = "ON".equals(power);
        System.out.println("iLO 3 HOST_POWER=" + power);
        openUseAndClose(server, on);
        // seconde ouverture immédiate : ni console restée occupée, ni session web fuitée
        openUseAndClose(server, on);
    }

    @Test
    public void busyConsoleIsReportedWithoutSeizing() throws Exception {
        IloServer server = LiveSupport.server(Generation.ILO3);
        IloSession a = IloSessions.open(server, null);
        IloSession b = IloSessions.open(server, null);
        try {
            Events ea = new Events();
            ConsoleSession first = a.openConsole(ea, ConsoleMode.NEW);
            try {
                assertTrue(ea.connected.await(20, TimeUnit.SECONDS));
                try {
                    ConsoleSession second = b.openConsole(new Events(), ConsoleMode.NEW);
                    // l'iLO 3 peut accepter une seconde session selon sa licence : on la ferme proprement
                    second.close();
                } catch (eu.lerenard.ilo.core.kvm.ConsoleBusyException e) {
                    assertEquals(false, e.canShare());
                }
            } finally {
                first.close();
            }
        } finally {
            b.close();
            a.close();
        }
    }
}
