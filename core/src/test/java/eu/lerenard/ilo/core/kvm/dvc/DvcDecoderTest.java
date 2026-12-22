package eu.lerenard.ilo.core.kvm.dvc;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.kvm.FrameSink;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Flux construits à la main (états documentés dans docs/protocol-ilo2.md). */
public class DvcDecoderTest {
    private static final class Rec implements FrameSink, DvcDecoder.Control {
        final List<String> events = new ArrayList<>();
        final List<int[]> blocks = new ArrayList<>();
        int refreshes;
        int keyChanges;

        @Override
        public void onConnected() {
        }

        @Override
        public void onResize(int w, int h) {
            events.add("resize " + w + "x" + h);
        }

        @Override
        public void onBlock(int x, int y, int w, int h, int[] argb) {
            events.add("block " + x + "," + y);
            blocks.add(argb);
        }

        @Override
        public void onStatus(String field, String text) {
            events.add("status " + field + "=" + text);
        }

        @Override
        public void onSeized() {
            events.add("seized");
        }

        @Override
        public void onClosed(String reasonOrNull) {
        }

        @Override
        public void requestRefresh() {
            refreshes++;
        }

        @Override
        public void changeKey() {
            keyChanges++;
        }
    }

    private static List<Integer> bits(int... v) {
        List<Integer> l = new ArrayList<>();
        for (int b : v) {
            l.add(b);
        }
        return l;
    }

    private static byte[] decodeBits(List<Integer> b) {
        return DvcDifferentialTest.bitsToBytes(b);
    }

    private static Rec run(byte[]... chunks) {
        Rec rec = new Rec();
        DvcDecoder dec = new DvcDecoder(rec, rec);
        for (byte[] c : chunks) {
            dec.feed(c, 0, c.length);
        }
        return rec;
    }

    @Test
    public void modeSetAnnouncesScreenSize() {
        Rec r = run(DvcDifferentialTest.modeHeader(2, 1, 3));
        assertEquals(List.of("resize 32x19"), r.events);
    }

    @Test
    public void zeroSizeMeansNoVideoAndNoBlocks() {
        Rec r = run(DvcDifferentialTest.modeHeader(2, 0, 0));
        assertEquals(List.of("status text=No Video"), r.events);
    }

    @Test
    public void greyPixelThenRepeatFillsOneBlock() {
        // PIXGREY 0xA (nouveau gris) + PIXRPT, PIXRPT1, PIXRPTSTD1 = 7 (non standard), 255 répétitions.
        List<Integer> b = bits(0, 0, 0, 0);
        DvcDifferentialTest.field(b, 0xA, 4);
        b.add(1);
        b.add(1);
        DvcDifferentialTest.field(b, 7, 3);
        DvcDifferentialTest.field(b, 255, 8);
        Rec r = run(DvcDifferentialTest.modeHeader(1, 1, 0), decodeBits(b));
        assertEquals(List.of("resize 16x16", "block 0,0"), r.events);
        int[] expected = new int[256];
        Arrays.fill(expected, 0xFFAAAAAA);
        assertArrayEquals(expected, r.blocks.get(0));
    }

    @Test
    public void firmwareCommandsReachTheConnection() {
        Rec r = run(DvcDifferentialTest.modeHeader(2, 1, 0));
        r.events.clear();
        // changement de clé (9), cadence 25 (3, paramètre 25), prise de contrôle (10) : chacun après resynchronisation.
        DvcDecoder dec = new DvcDecoder(r, r);
        byte[][] seq = {
            DvcDifferentialTest.modeHeader(2, 1, 0), fw(9), DvcDifferentialTest.modeHeader(2, 1, 0), fw(3, 25),
            DvcDifferentialTest.modeHeader(2, 1, 0), fw(10)};
        for (byte[] s : seq) {
            dec.feed(s, 0, s.length);
        }
        assertEquals(1, r.keyChanges);
        assertTrue(r.events.contains("status framerate=25"));
        assertTrue(r.events.contains("seized"));
    }

    @Test
    public void printChannelFourReachesTextStatus() {
        List<Integer> b = bits(1, 0, 1, 1, 1);
        DvcDifferentialTest.field(b, 2, 8); // commande 2 : impression
        b.add(0);
        DvcDifferentialTest.field(b, 4, 8); // canal 4 : texte
        for (char c : "Hi".toCharArray()) {
            DvcDifferentialTest.field(b, c, 8);
        }
        DvcDifferentialTest.field(b, 0, 8);
        Rec r = run(DvcDifferentialTest.modeHeader(1, 1, 0), decodeBits(b));
        assertTrue(r.events.toString(), r.events.contains("status text=Hi"));
    }

    @Test
    public void exitCommandLatchesAndAsksForRefresh() {
        Rec r = run(DvcDifferentialTest.modeHeader(1, 1, 0), fw(1));
        assertEquals(1, r.refreshes);
    }

    private static byte[] fw(int cmd, int... params) {
        List<Integer> b = bits(1, 0, 1, 1, 1);
        for (int p : params) {
            DvcDifferentialTest.field(b, p, 8);
            b.add(1);
        }
        DvcDifferentialTest.field(b, cmd, 8);
        b.add(0);
        return decodeBits(b);
    }
}
