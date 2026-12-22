package eu.lerenard.ilo.core.kvm.pointer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.kvm.ConsoleSession;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class MousePointerTest {
    private static final int W = 800;
    private static final int H = 600;

    /** Hôte simulé : le pointeur est accéléré comme sous Windows, dessiné en flèche 12x18, bloqué aux bords. */
    private static final class FakeHost implements ConsoleSession, PixelSource {
        double x = 300, y = 300;
        boolean drawPointer = true;

        static double gain(double raw) {
            return raw < 8 ? 0.55 + 0.45 * raw / 8 : 1.0 + (Math.min(raw, 48) - 8) / 40.0;
        }

        @Override public void mouseMove(int dx, int dy) {
            double magnitude = Math.hypot(dx, dy);
            if (magnitude == 0) {
                return;
            }
            double k = gain(magnitude);
            x = Math.max(0, Math.min(W - 1, x + dx * k));
            y = Math.max(0, Math.min(H - 1, y + dy * k));
        }

        @Override public int width() { return W; }
        @Override public int height() { return H; }

        @Override public boolean copyPixels(int[] dst) {
            Arrays.fill(dst, 0xFF203040);
            if (drawPointer) {
                int px = (int) Math.round(x), py = (int) Math.round(y);
                for (int j = 0; j < 18; j++) {
                    for (int i = 0; i < 12; i++) {
                        if (px + i < W && py + j < H) {
                            dst[(py + j) * W + px + i] = 0xFFFFFFFF;
                        }
                    }
                }
            }
            return true;
        }

        @Override public void keyDown(int hidUsage) { }
        @Override public void keyUp(int hidUsage) { }
        @Override public void releaseAllKeys() { }
        @Override public void typeText(String text) { }
        @Override public void mouseButton(int button, boolean down) { }
        @Override public void ctrlAltDel() { }
        @Override public void refresh() { }
        @Override public boolean isOpen() { return true; }
        @Override public void close() { }
    }

    @Test
    public void calibrationRecoversTheHostAccelerationCurve() throws Exception {
        FakeHost host = new FakeHost();
        MouseCalibration cal = new MouseCalibrator(0, 0).calibrate(host, host, null, null);
        for (int step : new int[] {1, 4, 8, 16, 32}) {
            double expected = FakeHost.gain(step) * step;
            assertEquals("pas " + step, expected, cal.host(step), expected * 0.06 + 0.3);
        }
    }

    @Test
    public void calibrationFailsClearlyWhenThePointerIsNotInTheVideo() {
        FakeHost host = new FakeHost();
        host.drawPointer = false;
        try {
            new MouseCalibrator(0, 0).calibrate(host, host, null, null);
            throw new AssertionError("une exception était attendue");
        } catch (MouseCalibrator.CalibrationException expected) {
            assertTrue(expected.getMessage().contains("introuvable"));
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    public void compensatedMovementFollowsTheLocalPointerWithoutDrift() throws Exception {
        FakeHost host = new FakeHost();
        MouseCalibration cal = new MouseCalibrator(0, 0).calibrate(host, host, null, null);
        MouseCompensator comp = new MouseCompensator();
        comp.setCalibration(cal);
        host.x = 100;
        host.y = 100;
        double wantedX = 0, wantedY = 0;
        int[][] gestures = {{1, 0}, {2, 1}, {5, 3}, {12, -4}, {30, 20}, {3, 3}, {-7, 2}, {1, 1}, {1, 1}, {1, 1}, {60, 0}, {-2, -2}};
        for (int round = 0; round < 6; round++) {
            for (int[] g : gestures) {
                wantedX += g[0];
                wantedY += g[1];
                for (int[] e : comp.plan(g[0], g[1])) {
                    host.mouseMove(e[0], e[1]);
                }
            }
        }
        assertEquals(100 + wantedX, host.x, 4.0);
        assertEquals(100 + wantedY, host.y, 4.0);
    }

    @Test
    public void withoutCalibrationMovementIsPassedThroughWithCarriedRemainders() {
        MouseCompensator comp = new MouseCompensator();
        int sum = 0;
        for (int i = 0; i < 10; i++) {
            for (int[] e : comp.plan(0.4, 0)) {
                sum += e[0];
            }
        }
        assertEquals(4, sum);
    }

    @Test
    public void aHugeMoveDoesNotLeaveAnUnboundedRemainderForTheNextOne() throws Exception {
        FakeHost host = new FakeHost();
        MouseCompensator comp = new MouseCompensator();
        comp.setCalibration(new MouseCalibrator(0, 0).calibrate(host, host, null, null));
        comp.plan(-3000, -3000); // retour au coin : bien au-delà de ce qu'un seul geste peut envoyer
        double total = 0;
        for (int[] e : comp.plan(10, 0)) {
            total += Math.hypot(e[0], e[1]);
        }
        assertTrue("un geste de 10 px ne doit pas rejouer le retour au coin : " + total, total < 40);
    }

    @Test
    public void calibrationSurvivesSerialization() {
        MouseCalibration cal = new MouseCalibration(new int[] {1, 8, 64}, new double[] {0.57, 8.0, 133.5});
        MouseCalibration back = MouseCalibration.parse(cal.serialize());
        assertNotNull(back);
        assertEquals(cal.host(5), back.host(5), 0.01);
        assertNull(MouseCalibration.parse("n'importe quoi"));
        assertNull(MouseCalibration.parse(null));
    }
}
