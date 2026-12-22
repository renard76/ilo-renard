package eu.lerenard.ilo.core.kvm.lo100;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.kvm.FrameSink;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import org.junit.Test;

/**
 * Décodeur vidéo du LO100 : flux réel capturé (écran de verrouillage Windows 800×600, 32 bits, tuiles 32×32 en
 * RLE) puis messages synthétiques couvrant les autres formats (brut, 16 bits, 8 bits indexé, texte 80×25 avec
 * police, 4 bits).
 */
public class Lo100ScreenTest {
    /** Récepteur qui reconstitue l'image. */
    static final class Fb implements FrameSink {
        int w;
        int h;
        int[] px = new int[0];
        final List<String> events = new ArrayList<>();
        final List<int[]> blocks = new ArrayList<>();

        @Override
        public void onConnected() {
        }

        @Override
        public void onResize(int width, int height) {
            w = width;
            h = height;
            px = new int[w * h];
            events.add("resize " + w + "x" + h);
        }

        @Override
        public void onBlock(int x, int y, int bw, int bh, int[] argb) {
            assertEquals(bw * bh, argb.length);
            blocks.add(new int[] {x, y, bw, bh});
            for (int r = 0; r < bh; r++) {
                System.arraycopy(argb, r * bw, px, (y + r) * w + x, bw);
            }
        }

        @Override
        public void onStatus(String field, String text) {
        }

        @Override
        public void onSeized() {
        }

        @Override
        public void onClosed(String reasonOrNull) {
        }

        int at(int x, int y) {
            return px[y * w + x];
        }
    }

    private static Lo100Reader reader(byte[] stream, Fb fb) {
        return new Lo100Reader(null, new ByteArrayInputStream(stream), fb, new Lo100Reader.Handler() {
        }, () -> true);
    }

    private static void drain(Lo100Reader r) throws Exception {
        while (r.readMessage()) {
            // un message par tour
        }
    }

    // --- flux réel -----------------------------------------------------------------------------------------

    @Test
    public void decodesTheCapturedWindowsLockScreen() throws Exception {
        byte[] stream;
        try (InputStream in = new GZIPInputStream(
                getClass().getResourceAsStream("/lo100/windows-lockscreen-800x600.bin.gz"))) {
            stream = in.readAllBytes();
        }
        Fb fb = new Fb();
        drain(reader(stream, fb));
        assertEquals(800, fb.w);
        assertEquals(600, fb.h);
        // ciel bleu (b > r) à droite de l'arche, rocher plus clair que la grotte, grotte sombre en haut à gauche
        int sky = fb.at(480, 140);
        assertTrue("ciel : " + Integer.toHexString(sky), (sky & 0xFF) > ((sky >> 16) & 0xFF) + 40);
        assertTrue("grotte sombre", (fb.at(10, 10) & 0xFF) < 40);
        // le texte blanc « 14:56 » : pixels très clairs dans la zone de l'horloge
        int white = 0;
        for (int y = 360; y < 440; y++) {
            for (int x = 20; x < 230; x++) {
                if ((fb.at(x, y) & 0xFFFFFF) > 0xE0E0E0) {
                    white++;
                }
            }
        }
        assertTrue("texte de l'horloge : " + white, white > 400);
        // alpha opaque partout
        for (int p : fb.px) {
            assertEquals(0xFF, p >>> 24);
        }
        CRC32 crc = new CRC32();
        for (int p : fb.px) {
            crc.update(p);
            crc.update(p >> 8);
            crc.update(p >> 16);
        }
        // Checksum BGR du PNG de cette séquence, inspecté visuellement.
        assertEquals(0x19A82F44L, crc.getValue());
    }

    // --- messages synthétiques -------------------------------------------------------------------------------

    private static final class Msg {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();

        Msg cmd(int c) {
            o.write(c);
            return this;
        }

        Msg u8(int v) {
            o.write(v);
            return this;
        }

        Msg u16(int v) {
            o.write(v);
            o.write(v >> 8);
            return this;
        }

        Msg i32(int v) {
            o.write(v);
            o.write(v >> 8);
            o.write(v >> 16);
            o.write(v >> 24);
            return this;
        }

        Msg bytes(byte[] b) {
            o.write(b, 0, b.length);
            return this;
        }

        byte[] done() {
            return o.toByteArray();
        }
    }

    private static byte[] cat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            o.write(p, 0, p.length);
        }
        return o.toByteArray();
    }

    private static byte[] vesa(int mode, int w, int h, int bpp) {
        return new Msg().cmd(225).u16(mode).u16(w).u16(h).u16(bpp).done();
    }

    private static byte[] bitBlt(int type, int fontH, int fontW, int x, int y, int w, int h, byte[] data) {
        return new Msg().cmd(226).u16(type).u8(fontH).u8(fontW).u16(0).u16(0).u16(0).u16(0).u16(x).u16(y).u16(w)
                .u16(h).i32(data.length).bytes(data).done();
    }

    private static byte[] enhance(int type, int tw, int th, int trip, int rep, int[] tiles, byte[] data) {
        Msg m = new Msg().cmd(227).u16(type).u8(tw).u8(th).i32(trip).i32(rep).i32(0).i32(data.length);
        int[] low = new int[64];
        int[] high = new int[64];
        for (int t : tiles) { // t = rangée * 64 + colonne
            int row = t / 64;
            int col = t % 64;
            if (col < 32) {
                low[row] |= 1 << col;
            } else {
                high[row] |= 1 << (col - 32);
            }
        }
        for (int i = 0; i < 64; i++) {
            m.i32(low[i]).i32(high[i]);
        }
        return m.bytes(data).done();
    }

    private static byte[] palette(int[][] attrs, int[][] pal) {
        Msg m = new Msg().cmd(230).u16(attrs.length);
        for (int[] a : attrs) {
            m.u8(a[0]).u8(a[1]);
        }
        m.u16(pal.length);
        for (int[] p : pal) {
            m.u8(p[0]).u8(p[1]).u8(p[2]).u8(p[3]);
        }
        return m.done();
    }

    @Test
    public void rawTrueColourTilesAreClippedAtTheScreenEdge() throws Exception {
        // écran 40×20 en 32 bits, tuiles 32×32 : la tuile (0,1) déborde à droite et en bas
        int tw = 32;
        int th = 32;
        ByteArrayOutputStream tile = new ByteArrayOutputStream();
        for (int y = 0; y < th; y++) {
            for (int x = 0; x < tw; x++) {
                tile.write(x); // bleu
                tile.write(y); // vert
                tile.write(0x80); // rouge
                tile.write(0);
            }
        }
        byte[] t = tile.toByteArray();
        Fb fb = new Fb();
        drain(reader(cat(vesa(0x11c, 40, 20, 32), enhance(496, tw, th, 0x55, 0xAA, new int[] {1}, t)), fb));
        assertEquals(0xFF000000 | 0x80 << 16 | 0 << 8 | 0, fb.at(32, 0)); // x=0 de la tuile 1 : B=0, G=0
        assertEquals(0xFF000000 | 0x80 << 16 | 19 << 8 | 7, fb.at(39, 19));
        assertEquals(0xFF000000, fb.at(0, 0)); // tuile 0 non désignée
    }

    /** Encodeur RLE de test : 0x55 + valeur = 3 répétitions ; 0xAA + n + valeur = n+1 répétitions. */
    private static byte[] rle(int trip, int rep, int[] values) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int i = 0;
        while (i < values.length) {
            int v = values[i];
            int run = 1;
            while (i + run < values.length && values[i + run] == v && run < 200) {
                run++;
            }
            if (run == 3) {
                o.write(trip);
                o.write(v);
            } else if (run >= 2) {
                o.write(rep);
                o.write(run - 1);
                o.write(v);
            } else if (v == trip) {
                o.write(rep);
                o.write(1);
            } else if (v == rep) {
                o.write(rep);
                o.write(0);
            } else {
                o.write(v);
            }
            i += run;
        }
        return o.toByteArray();
    }

    @Test
    public void hlcDecodesRunLengthPlanesIncludingEscapedMarkers() throws Exception {
        int trip = 0x55;
        int rep = 0xAA;
        int n = 4 * 4;
        int[] blue = new int[n];
        int[] green = new int[n];
        int[] red = new int[n];
        for (int i = 0; i < n; i++) {
            blue[i] = i < 8 ? 0x55 : 0xAA; // valeurs qui sont aussi des marqueurs : échappées
            green[i] = i % 5 == 0 ? 10 : 20;
            red[i] = i < 3 ? 255 : 7; // exactement 3 répétitions, puis un long run
        }
        byte[] pb = rle(trip, rep, blue);
        byte[] pg = rle(trip, rep, green);
        byte[] pr = rle(trip, rep, red);
        byte[] data = new Msg().i32(pb.length).i32(pg.length).i32(pr.length).bytes(pb).bytes(pg).bytes(pr).done();
        Fb fb = new Fb();
        drain(reader(cat(vesa(0x11c, 4, 4, 32), enhance(0x81f2, 4, 4, trip, rep, new int[] {0}, data)), fb));
        for (int i = 0; i < n; i++) {
            int expect = 0xFF000000 | red[i] << 16 | green[i] << 8 | blue[i];
            assertEquals("pixel " + i, expect, fb.at(i % 4, i / 4));
        }
    }

    @Test
    public void sixteenBitPixelsAreExpandedFromRgb565() throws Exception {
        // 2×1 pixels : rouge pur (0xF800) et vert pur (0x07E0), petit-boutiste
        byte[] data = {0x00, (byte) 0xF8, (byte) 0xE0, 0x07};
        Fb fb = new Fb();
        drain(reader(cat(vesa(0x111, 2, 1, 16), bitBlt(256, 0, 0, 0, 0, 2, 1, data)), fb));
        assertEquals(0xFFFF0000, fb.at(0, 0));
        assertEquals(0xFF00FF00, fb.at(1, 0));
    }

    @Test
    public void eightBitScreenUsesTheServerPalette() throws Exception {
        Fb fb = new Fb();
        byte[] idx = {0, 1, 2, 3};
        byte[] stream = cat(vesa(0x101, 4, 1, 8), palette(new int[0][], new int[][] {{0, 0, 0, 0}, {1, 255, 0, 0},
                {2, 0, 255, 0}, {3, 0, 0, 255}}), bitBlt(256, 0, 0, 0, 0, 4, 1, idx));
        Lo100Reader r = reader(cat(stream, palette(new int[0][], new int[][] {{1, 1, 2, 3}})), fb);
        for (int i = 0; i < 3; i++) {
            assertTrue(r.readMessage());
        }
        assertEquals(0xFF000000, fb.at(0, 0));
        assertEquals(0xFFFF0000, fb.at(1, 0));
        assertEquals(0xFF00FF00, fb.at(2, 0));
        assertEquals(0xFF0000FF, fb.at(3, 0));
        // un changement de palette repeint l'écran sans nouvelle donnée
        drain(r);
        assertEquals(0xFF010203, fb.at(1, 0));
        assertEquals(0xFF00FF00, fb.at(2, 0));
        assertEquals(0xFF0000FF, fb.at(3, 0));
    }

    @Test
    public void textModeDrawsGlyphsFromTheFontSentByTheBmc() throws Exception {
        // mode 3 : 80×25 cellules de 8×16 ; la lettre « A » (code 65) est un bloc plein sur la ligne 0 du glyphe
        byte[] font = new byte[65536];
        font[65 * 32] = (byte) 0xFF;
        font[65 * 32 + 1] = (byte) 0x81;
        int cells = 80 * 25;
        byte[] ascii = new byte[cells];
        byte[] attr = new byte[cells];
        ascii[0] = 65;
        attr[0] = 0x1F; // blanc sur bleu foncé
        ascii[81] = 65; // cellule (1, 1)
        attr[81] = 0x4E; // jaune sur rouge
        byte[] data = new byte[2 * cells + 65536];
        System.arraycopy(ascii, 0, data, 0, cells);
        System.arraycopy(attr, 0, data, cells, cells);
        System.arraycopy(font, 0, data, 2 * cells, 65536);
        int[][] attrs = new int[16][];
        int[][] pal = new int[16][];
        int[] r = {0, 0, 0, 0, 170, 170, 170, 170, 85, 85, 85, 85, 255, 255, 255, 255};
        int[] g = {0, 0, 170, 170, 0, 0, 85, 170, 85, 85, 255, 255, 85, 85, 255, 255};
        int[] b = {0, 170, 0, 170, 0, 170, 0, 170, 85, 255, 85, 255, 85, 255, 85, 255};
        for (int i = 0; i < 16; i++) {
            attrs[i] = new int[] {i, i};
            pal[i] = new int[] {i, r[i], g[i], b[i]};
        }
        Fb fb = new Fb();
        byte[] stream = cat(vesa(3, 640, 400, 4), palette(attrs, pal),
                bitBlt(263, 16, 8, 0, 0, 80, 25, data));
        drain(reader(stream, fb));
        assertEquals(640, fb.w);
        assertEquals(400, fb.h);
        int blueBg = 0xFF000000 | 0 << 16 | 0 << 8 | 170; // attribut 1 = bleu
        int white = 0xFFFFFFFF; // attribut 15
        assertEquals(white, fb.at(0, 0)); // ligne 0 du glyphe : 8 pixels allumés
        assertEquals(white, fb.at(7, 0));
        assertEquals(white, fb.at(0, 1)); // ligne 1 : 0x81 = colonnes 0 et 7
        assertEquals(blueBg, fb.at(1, 1));
        assertEquals(white, fb.at(7, 1));
        assertEquals(blueBg, fb.at(3, 5)); // fond du glyphe
        // cellule (1, 1) : jaune (14) sur rouge (4), origine (8, 16)
        assertEquals(0xFF000000 | 255 << 16 | 255 << 8 | 85, fb.at(8, 16));
        assertEquals(0xFF000000 | 170 << 16, fb.at(10, 16 + 5));
        // cellule vide : attribut 0 → noir sur noir
        assertEquals(0xFF000000, fb.at(100, 100));
    }

    @Test
    public void textRefreshAndBlinkPreserveUnchangedCellsAroundAPartialUpdate() throws Exception {
        byte[] font = new byte[32 * 67];
        font['A' * 32] = (byte) 0x80;
        font['B' * 32] = (byte) 0x40;
        byte[] mode = vesa(3, 640, 400, 4);
        byte[] update = bitBlt(257, 16, 8, 2, 1, 1, 1, new byte[] {'B'});
        Fb fb = new Fb();
        Lo100Reader r = reader(cat(mode,
                bitBlt(260, 16, 8, 0, 0, 80, 25, font),
                bitBlt(257, 16, 8, 0, 0, 1, 1, new byte[] {'A'}),
                mode, update, new Msg().cmd(235).i32(1).done()), fb);
        drain(r);
        assertEquals(0xFFFFFFFF, fb.at(0, 0));
        assertEquals(0xFF000000, fb.at(16, 16));
        assertEquals(0xFFFFFFFF, fb.at(17, 16));
        r.screen().toggleBlink();
        assertEquals(0xFFFFFFFF, fb.at(0, 0));
        assertEquals(0xFFFFFFFF, fb.at(17, 16));
    }

    @Test
    public void textCursorIsDrawnAndMovedWithoutLeavingATrace() throws Exception {
        int cells = 80 * 25;
        byte[] data = new byte[2 * cells];
        for (int i = 0; i < cells; i++) {
            data[2 * i] = ' ';
            data[2 * i + 1] = 0x07;
        }
        int[][] attrs = new int[16][];
        int[][] pal = new int[16][];
        for (int i = 0; i < 16; i++) {
            attrs[i] = new int[] {i, i};
            pal[i] = new int[] {i, i == 7 ? 200 : 0, i == 7 ? 200 : 0, i == 7 ? 200 : 0};
        }
        Fb fb = new Fb();
        byte[] stream = cat(vesa(3, 640, 400, 4), palette(attrs, pal), bitBlt(264, 16, 8, 0, 0, 80, 25, data),
                new Msg().cmd(234).u8(2).u8(1).u8(14).u8(15).done());
        Lo100Reader r = reader(cat(stream, new Msg().cmd(234).u8(5).u8(3).u8(14).u8(15).done()), fb);
        for (int i = 0; i < 4; i++) {
            assertTrue(r.readMessage());
        }
        int cursor = 0xFF000000 | 200 << 16 | 200 << 8 | 200;
        assertEquals(cursor, fb.at(2 * 8 + 3, 16 + 14));
        assertEquals(cursor, fb.at(2 * 8, 16 + 15));
        assertEquals(0xFF000000, fb.at(2 * 8, 16 + 13));
        drain(r);
        assertEquals(0xFF000000, fb.at(2 * 8 + 3, 16 + 14)); // ancien emplacement effacé
        assertEquals(cursor, fb.at(5 * 8 + 3, 3 * 16 + 14));
    }

    @Test
    public void fourBitGraphicsGoThroughTheAttributeTable() throws Exception {
        int[][] attrs = new int[16][];
        int[][] pal = new int[16][];
        for (int i = 0; i < 16; i++) {
            attrs[i] = new int[] {i, 15 - i}; // attribut i → entrée de palette 15 - i
            pal[i] = new int[] {i, i * 16, 0, 0};
        }
        // 4×1 pixels, 2 par octet : nibbles forts d'abord pour un j impair (ordre de l'applet) : 1,2,3,4
        byte[] data = {0x12, 0x34};
        Fb fb = new Fb();
        drain(reader(cat(vesa(0x12, 4, 1, 4), palette(attrs, pal), bitBlt(256, 0, 0, 0, 0, 4, 1, data)), fb));
        // largeur paire : j = 3 (impair) → quartet bas du premier octet ; les valeurs lues sont 2,1,4,3
        int[] expectIdx = {15 - 2, 15 - 1, 15 - 4, 15 - 3};
        for (int i = 0; i < 4; i++) {
            assertEquals("pixel " + i, 0xFF000000 | (expectIdx[i] * 16) << 16, fb.at(i, 0));
        }
    }

    @Test
    public void onlyTheChangedBoundingBoxIsEmitted() throws Exception {
        Fb fb = new Fb();
        byte[] px = new byte[4 * 4 * 4];
        byte[] initial = bitBlt(256, 0, 0, 10, 10, 4, 4, px);
        px[(1 * 4 + 1) * 4 + 2] = (byte) 0xFF; // un seul pixel rouge au centre
        byte[] change = bitBlt(256, 0, 0, 10, 10, 4, 4, px);
        Lo100Reader r = reader(cat(vesa(0x11c, 64, 64, 32), initial, change, change), fb);
        assertTrue(r.readMessage());
        assertTrue(r.readMessage());
        int before = fb.blocks.size();
        assertTrue(r.readMessage());
        assertEquals(before + 1, fb.blocks.size());
        int[] last = fb.blocks.get(fb.blocks.size() - 1);
        assertEquals(11, last[0]);
        assertEquals(11, last[1]);
        assertEquals(1, last[2]);
        assertEquals(1, last[3]);
        // ré-émettre la même image n'envoie rien
        drain(r);
        assertEquals(before + 1, fb.blocks.size());
    }

    @Test
    public void standbyPowerBlanksTheScreenAndReportsNoSignal() throws Exception {
        final boolean[] standby = {false};
        Fb fb = new Fb();
        Lo100Reader.Handler h = new Lo100Reader.Handler() {
            @Override
            public void onStandbyPower() {
                standby[0] = true;
            }
        };
        byte[] px = new byte[4 * 4];
        java.util.Arrays.fill(px, (byte) 0xFF);
        byte[] stream = cat(vesa(0x11c, 4, 1, 32), bitBlt(256, 0, 0, 0, 0, 4, 1, px),
                new Msg().cmd(228).bytes(new byte[15]).done());
        Lo100Reader r = new Lo100Reader(null, new ByteArrayInputStream(stream), fb, h, () -> true);
        drain(r);
        assertTrue(standby[0]);
        assertEquals(640, fb.w);
        assertEquals(480, fb.h);
        assertEquals(0xFF000000, fb.at(0, 0));
    }
}
