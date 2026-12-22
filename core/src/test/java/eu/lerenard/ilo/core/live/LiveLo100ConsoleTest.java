package eu.lerenard.ilo.core.live;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.IloSessions;
import eu.lerenard.ilo.core.kvm.ConsoleBusyException;
import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameSink;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Console du LO100 en direct (protocole Mahogany, port 80). Nécessite {@code ILO_LIVE=1}, {@code LO100_HOST},
 * {@code LO100_USER}, {@code LO100_PASSWORD}. La capture n'envoie aucune frappe. {@code LO100_WAKE_DISPLAY=1}
 * autorise un léger mouvement de souris si l'écran est en veille. Le test HID séparé exige
 * {@code LO100_PROMPT_CONFIRMED=1} et un champ de texte visible contrôlé manuellement ; il tape une seule
 * lettre « x », sans validation. Aucune commande d'alimentation. Les PNG restent dans un dossier temporaire
 * privé dont le chemin est affiché par le test.
 */
public class LiveLo100ConsoleTest {
    private static String host;
    private static String user;
    private static String password;

    private static final class Events implements FrameSink {
        final CountDownLatch connected = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);
        final List<String> log = new CopyOnWriteArrayList<>();
        volatile int width;
        volatile int height;
        volatile String closedReason = "pas fermée";
        private int[] fb;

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
            for (int r = 0; r < h; r++) {
                System.arraycopy(argb, r * w, fb, (y + r) * width + x, w);
            }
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

        synchronized boolean hasVisibleImage() {
            if (fb != null) {
                for (int p : fb) {
                    if ((p & 0xFFFFFF) != 0) {
                        return true;
                    }
                }
            }
            return false;
        }

        synchronized void savePng(Path path) throws IOException {
            assertTrue("Aucune image à enregistrer", fb != null && width > 0 && height > 0);
            BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            img.setRGB(0, 0, width, height, fb, 0, width);
            assertTrue("Encodeur PNG absent", ImageIO.write(img, "png", path.toFile()));
            System.out.println("Capture LO100 : " + path);
        }
    }

    @BeforeClass
    public static void gate() {
        Assume.assumeTrue("ILO_LIVE != 1 : tests en direct ignorés", LiveSupport.enabled());
        host = System.getenv("LO100_HOST");
        user = System.getenv("LO100_USER");
        password = System.getenv("LO100_PASSWORD");
        Assume.assumeTrue("LO100_HOST / LO100_USER / LO100_PASSWORD non définis",
                host != null && user != null && password != null);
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

    private static void waitForVideo(Events e, ConsoleSession console, boolean wakeDisplay)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        long nextWake = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (console.isOpen() && System.nanoTime() < deadline && !e.hasVisibleImage()) {
            if (wakeDisplay && System.nanoTime() >= nextWake) {
                console.mouseMove(2, 2);
                console.mouseMove(-2, -2);
                nextWake = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            }
            Thread.sleep(250);
        }
        assertTrue("Aucune image non noire : " + e.log, e.hasVisibleImage());
        // L'image initiale arrive en plusieurs mises à jour.
        Thread.sleep(1000);
        assertTrue("Console interrompue : " + e.log, console.isOpen());
    }

    private static void capture(Path png) throws Exception {
        Events e = new Events();
        try (IloSession session = IloSessions.open(server(), null)) {
            ConsoleSession console = session.openConsole(e, ConsoleMode.NEW);
            try (console) {
                assertTrue("Console non connectée : " + e.log, e.connected.await(20, TimeUnit.SECONDS));
                waitForVideo(e, console, "1".equals(System.getenv("LO100_WAKE_DISPLAY")));
                e.savePng(png);
            }
            assertFalse(console.isOpen());
            assertTrue("onClosed non reçu", e.closed.await(10, TimeUnit.SECONDS));
            assertNull("Fermeture normale attendue", e.closedReason);
        }
    }

    @Test
    public void connectsDecodesVideoAndReconnectsImmediately() throws Exception {
        Path dir = Files.createTempDirectory("ilo-renard-lo100-");
        capture(dir.resolve("console-1.png"));
        capture(dir.resolve("console-2.png"));
    }

    @Test
    public void typesOneKeyAtTheVisuallyConfirmedPrompt() throws Exception {
        Assume.assumeTrue("Confirmer visuellement un champ de texte de test avant d'autoriser la frappe",
                "1".equals(System.getenv("LO100_PROMPT_CONFIRMED")));
        Path dir = Files.createTempDirectory("ilo-renard-lo100-hid-");
        Events e = new Events();
        try (IloSession session = IloSessions.open(server(), null);
                ConsoleSession console = session.openConsole(e, ConsoleMode.NEW)) {
            assertTrue("Contrôle total attendu : " + e.log, e.log.contains("status control=full"));
            waitForVideo(e, console, false);
            e.savePng(dir.resolve("avant-x.png"));
            console.keyDown(0x1B); // usage HID de la touche X
            try {
                Thread.sleep(60);
            } finally {
                console.keyUp(0x1B);
            }
            Thread.sleep(1000);
            assertTrue("Console interrompue : " + e.log, console.isOpen());
            e.savePng(dir.resolve("apres-x.png"));
        }
    }

    @Test
    public void secondSessionIsReportedBusyThenSharedViewOnly() throws Exception {
        IloSession a = IloSessions.open(server(), null);
        IloSession b = IloSessions.open(server(), null);
        try {
            Events ea = new Events();
            ConsoleSession first = a.openConsole(ea, ConsoleMode.NEW);
            try {
                assertTrue(ea.connected.await(20, TimeUnit.SECONDS));
                Thread.sleep(1000);
                try {
                    b.openConsole(new Events(), ConsoleMode.NEW).close();
                    System.out.println("LO100 : seconde session NEW acceptée (pas de conflit de contrôle)");
                } catch (ConsoleBusyException busy) {
                    assertTrue(busy.canShare());
                    Events eb = new Events();
                    ConsoleSession viewer = b.openConsole(eb, ConsoleMode.SHARE);
                    try {
                        assertTrue(eb.connected.await(20, TimeUnit.SECONDS));
                        assertTrue(eb.log.contains("status control=view-only"));
                        viewer.mouseMove(10, 10); // ignoré en lecture seule
                    } finally {
                        viewer.close();
                    }
                }
                assertTrue(first.isOpen());
            } finally {
                first.close();
            }
        } finally {
            b.close();
            a.close();
        }
    }
}
