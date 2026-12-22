package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.kvm.ConsoleSession;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class ConsoleInputTest {
    private static class Target implements ConsoleSession {
        final List<String> ev = Collections.synchronizedList(new ArrayList<>());
        volatile boolean open = true;

        @Override
        public void keyDown(int h) {
            ev.add("D" + h);
        }

        @Override
        public void keyUp(int h) {
            ev.add("U" + h);
        }

        @Override
        public void releaseAllKeys() {
            ev.add("R");
        }

        @Override
        public void typeText(String t) {
        }

        @Override
        public void mouseMove(int dx, int dy) {
            ev.add("M" + dx + "," + dy);
        }

        @Override
        public void mouseButton(int b, boolean d) {
            ev.add("B" + b + d);
        }

        @Override
        public void ctrlAltDel() {
            ev.add("CAD");
        }

        @Override
        public void refresh() {
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() {
        }
    }

    @Test
    public void operationsKeepTheirOrderAndRunOffTheCallingThread() throws Exception {
        Target t = new Target();
        ConsoleInput in = new ConsoleInput();
        in.setTarget(t);
        in.keyDown(4);
        in.keyUp(4);
        in.mouseButton(1, true);
        in.ctrlAltDel();
        in.shutdown(); // laisse vider la file
        waitFor(t, 4);
        assertEquals(List.of("D4", "U4", "B1true", "CAD"), new ArrayList<>(t.ev));
    }

    @Test
    public void mouseMovesAreCoalescedWhileTheLinkIsBusy() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        Target t = new Target() {
            @Override
            public void keyDown(int h) {
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                super.keyDown(h);
            }
        };
        ConsoleInput in = new ConsoleInput();
        in.setTarget(t);
        in.keyDown(1); // bloque le thread d'envoi
        in.mouseMove(3, 1);
        in.mouseMove(4, 2);
        in.mouseMove(-1, 5);
        release.countDown();
        in.shutdown();
        waitFor(t, 2);
        assertEquals("D1", t.ev.get(0));
        assertEquals("M6,8", t.ev.get(1));
        assertEquals(2, t.ev.size());
    }

    @Test
    public void nothingIsSentWithoutAnOpenConsole() throws Exception {
        Target t = new Target();
        ConsoleInput in = new ConsoleInput();
        in.keyDown(1); // pas de cible
        in.setTarget(t);
        t.open = false;
        in.keyDown(2);
        in.shutdown();
        Thread.sleep(150);
        assertTrue(t.ev.isEmpty());
    }

    private static void waitFor(Target t, int n) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (t.ev.size() < n && System.nanoTime() < end) {
            Thread.sleep(5);
        }
    }
}
