package eu.lerenard.ilo.core.kvm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class FrameBufferTest {
    private static int[] solid(int w, int h, int argb) {
        int[] p = new int[w * h];
        Arrays.fill(p, argb);
        return p;
    }

    @Test
    public void blocksAreClippedToTheImageAndCopyChecksDimensions() {
        FrameBuffer fb = new FrameBuffer(null);
        AtomicInteger dirty = new AtomicInteger();
        fb.setListener(dirty::incrementAndGet);
        fb.onResize(20, 18);
        assertEquals(20, fb.width());
        assertEquals(18, fb.height());
        fb.onBlock(16, 16, 16, 16, solid(16, 16, 0xFF112233)); // dépasse à droite et en bas
        int[] px = new int[20 * 18];
        assertTrue(fb.copyPixels(px));
        assertEquals(0xFF000000, px[0]);
        assertEquals(0xFF112233, px[16 * 20 + 16]);
        assertEquals(0xFF112233, px[17 * 20 + 19]);
        assertEquals(0xFF000000, px[15 * 20 + 19]);
        assertFalse(fb.copyPixels(new int[10]));
        assertEquals(2, dirty.get());
    }

    @Test
    public void blockOutsideTheImageIsIgnored() {
        FrameBuffer fb = new FrameBuffer(null);
        AtomicInteger dirty = new AtomicInteger();
        fb.setListener(dirty::incrementAndGet);
        fb.onBlock(0, 0, 16, 16, solid(16, 16, 0xFFFFFFFF)); // aucune taille encore
        fb.onResize(16, 16);
        fb.onBlock(32, 0, 16, 16, solid(16, 16, 0xFFFFFFFF));
        assertEquals(1, dirty.get()); // seul onResize
    }

    @Test
    public void resizeToZeroGivesEmptyImageAndEventsAreForwarded() {
        final List<String> seen = new ArrayList<>();
        FrameBuffer fb = new FrameBuffer(new FrameSink() {
            @Override
            public void onConnected() {
                seen.add("connected");
            }

            @Override
            public void onResize(int w, int h) {
                seen.add("resize " + w + "x" + h);
            }

            @Override
            public void onBlock(int x, int y, int w, int h, int[] argb) {
                seen.add("block");
            }

            @Override
            public void onStatus(String field, String text) {
                seen.add("status " + field);
            }

            @Override
            public void onSeized() {
                seen.add("seized");
            }

            @Override
            public void onClosed(String reasonOrNull) {
                seen.add("closed " + reasonOrNull);
            }
        });
        fb.onConnected();
        fb.onResize(16, 16);
        fb.onResize(0, 0);
        fb.onStatus("text", "No Video");
        fb.onSeized();
        fb.onClosed(null);
        assertEquals(0, fb.width());
        assertTrue(fb.copyPixels(new int[0]));
        assertEquals(List.of("connected", "resize 16x16", "resize 0x0", "status text", "seized", "closed null"), seen);
    }
}
