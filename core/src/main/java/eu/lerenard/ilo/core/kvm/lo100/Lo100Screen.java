package eu.lerenard.ilo.core.kvm.lo100;

import eu.lerenard.ilo.core.kvm.FrameSink;
import java.util.Arrays;

/**
 * Écran distant du LO100 : émulation de la carte graphique VGA/Matrox du serveur telle que la décrit le flux
 * Mahogany (modes texte avec polices envoyées par le BMC, graphique 4 bits par plans d'attributs, 8 bits indexé,
 * 15/16/24/32 bits direct) puis conversion en blocs ARGB pour un {@link FrameSink}.
 *
 * <p>Le décodage est un portage des classes {@code PixelBufferImage}, {@code TextMode}, {@code GraphicMode},
 * {@code PaletteMgr}, {@code AttributeMgr} et {@code GraphicsMgr} de l'applet officielle (M2.JAR) ; voir
 * {@code docs/protocol-lo100.md}. Écarts volontaires : les écritures sont bornées à l'image (l'applet déborde
 * sur la ligne suivante si une tuile dépasse le bord), et la conversion attributs → palette n'est faite qu'en
 * mode texte ou 4 bits (l'applet l'applique aussi en 8 bits où le plan d'attributs est inutilisé).
 *
 * <p>Toutes les méthodes publiques du paquet sont synchronisées : le thread de lecture et le thread de
 * clignotement partagent l'état.
 */
final class Lo100Screen {
    // types de BitBlt (BiltType)
    static final int BIT_BLT_COPY = 256;
    static final int TEXT_ASCII = 257;
    static final int TEXT_ASCII_ATTRIBUTE_COMBO = 264;
    static final int SPECIAL_BLT_BIT_4BPP = 499;
    // types de EnhanceBitBlt
    static final int ENHANCE = 496;
    static final int ENHANCE_HLC = 498;
    static final int NEW_FRAME_FLAG = 0x8000;

    private static final int MAX_TILES = 64;
    private static final int FONT_BYTES = 65536;
    private static final int TEXT_CELLS = 8192;
    private static final int PALETTE = 256;
    private static final int ATTRIBUTES = 64;
    private static final int STANDBY_MODE = -1;

    private final FrameSink sink;

    // --- format d'écran ------------------------------------------------------------------------------------
    private boolean formatSet;
    private int mode = -2;
    private int announcedBpp;
    private boolean text;
    /** {@code ScreenMode.getBpp()} : 0 en texte, 4, 8, 15, 16, 24 ou 32. */
    private int fmtBpp;
    /** {@code m_bpp} de PixelBuffer : 8 pour les formats indexés, 16 pour 15 bits, sinon le bpp annoncé. */
    private int effBpp = 8;
    private int width;
    private int height;
    private boolean special4bpp;
    private int colorIndex;

    // plans
    private int[] pixel = new int[0];
    private byte[] pal = new byte[0];
    private byte[] attrScreen = new byte[0];
    private int[] shown = new int[0];

    // palette et table d'attributs (statiques dans l'applet : partagées entre les modes)
    private final int[] reds = new int[PALETTE];
    private final int[] greens = new int[PALETTE];
    private final int[] blues = new int[PALETTE];
    private int paletteSize = PALETTE;
    private final int[] attributes = new int[ATTRIBUTES];
    private boolean validPalette;

    // --- mode texte ------------------------------------------------------------------------------------------
    private int cellsW;
    private int cellsH;
    private int fontW = 8;
    private int fontH = 16;
    private int blitType;
    private final byte[] ascii = new byte[TEXT_CELLS];
    private final byte[] attrTable = new byte[TEXT_CELLS];
    private final byte[] font = new byte[FONT_BYTES];
    private boolean attrTableValid;
    private int cursorX = -1;
    private int cursorY = -1;
    private int startLine;
    private int stopLine;
    private boolean blinkPhaseOn;
    private boolean textBlinking;
    private boolean dbeSwap;
    private int primaryOffset;
    private int secondaryOffset;

    // zone sale
    private boolean dirty;
    private int dl;
    private int dt;
    private int dr;
    private int db;

    Lo100Screen(FrameSink sink) {
        this.sink = sink;
        resetPaletteDefaults();
    }

    private void resetPaletteDefaults() {
        for (int i = 0; i < PALETTE; i++) {
            reds[i] = ((i & 7) * 255 + 3) / 7;
            greens[i] = (((i >> 3) & 7) * 255 + 3) / 7;
            blues[i] = (((i >> 6) & 3) * 255 + 1) / 3;
        }
        for (int i = 0; i < ATTRIBUTES; i++) {
            attributes[i] = i;
        }
    }

    // --- modes -----------------------------------------------------------------------------------------------

    /** Largeur de l'écran dans les unités de l'{@code Invalidate} (cellules en mode texte). */
    synchronized int invalidateWidth() {
        return text ? cellsW : width;
    }

    synchronized int invalidateHeight() {
        return text ? cellsH : height;
    }

    synchronized int width() {
        return width;
    }

    synchronized int height() {
        return height;
    }

    synchronized boolean isText() {
        return text;
    }

    /** {@code InformVesaMode} : change le format si besoin et annonce la taille à l'afficheur. */
    synchronized void informVesaMode(int vesaMode, int w, int h, int bpp) {
        if (formatSet && vesaMode == mode && w == width && h == height && bpp == announcedBpp) {
            return;
        }
        announcedBpp = bpp;
        mode = vesaMode;
        special4bpp = false;
        formatSet = true;
        switch (vesaMode) {
            case 0:
            case 2:
            case 3:
            case 7:
                enterText(80, 25);
                break;
            case 1:
                enterText(40, 25);
                break;
            case 266:
                enterText(132, 43);
                break;
            default:
                enterGraphic(bpp);
        }
        height = h;
        width = w;
        effBpp = fmtBpp < 8 ? 8 : (fmtBpp == 15 ? 16 : bpp);
        allocate();
        sink.onResize(width, height);
        markAll();
        flush();
    }

    private void enterText(int cw, int ch) {
        text = true;
        fmtBpp = 0;
        cellsW = cw;
        cellsH = ch;
        fontW = 8;
        fontH = 16;
        blitType = 0;
        Arrays.fill(ascii, (byte) 0);
        Arrays.fill(attrTable, (byte) 0);
        cursorX = -1;
        cursorY = -1;
        startLine = 0;
        stopLine = 0;
        primaryOffset = 0;
        secondaryOffset = 0;
        blinkPhaseOn = false;
        textBlinking = false;
        dbeSwap = false;
        attrTableValid = false;
        if (!validPalette) {
            // constructeur de TextMode : palette noir/blanc de deux entrées
            paletteSize = 2;
            reds[0] = 0;
            greens[0] = 0;
            blues[0] = 0;
            reds[1] = 255;
            greens[1] = 255;
            blues[1] = 255;
            attributes[0] = 0;
            attributes[1] = 1;
        }
    }

    private void enterGraphic(int bpp) {
        text = false;
        fmtBpp = bpp;
        if (bpp < 15 && !validPalette) {
            int pSize = bpp == 8 ? 256 : 16;
            int aSize = bpp == 8 ? 0 : 16;
            paletteSize = pSize;
            for (int i = 0; i < pSize; i++) {
                reds[i] = ((i & 7) * 255 + 3) / 7;
                greens[i] = (((i >> 3) & 7) * 255 + 3) / 7;
                blues[i] = (((i >> 6) & 3) * 255 + 1) / 3;
            }
            for (int i = 0; i < aSize; i++) {
                attributes[i] = i;
            }
        }
    }

    private void allocate() {
        int n = Math.max(0, width) * Math.max(0, height);
        pixel = new int[n];
        pal = new byte[n];
        attrScreen = new byte[n];
        shown = new int[n];
    }

    /** {@code StandbyPower} : écran noir 640×480, signal vidéo absent. */
    synchronized void standbyPower() {
        informVesaMode(STANDBY_MODE, 640, 480, 16);
        Arrays.fill(pixel, 0);
        markAll();
        flush();
    }

    // --- palette ----------------------------------------------------------------------------------------------

    /** {@code SetPalette} : {@code attr} = paires (indice, valeur), {@code pal} = quadruplets (offset, rouge, vert, bleu). */
    synchronized void setPalette(byte[] attr, int attrCount, byte[] palette, int paletteCount) {
        validPalette |= paletteCount != 0;
        boolean colorsChanged = false;
        for (int i = 0; i < Math.min(paletteCount, PALETTE); i++) {
            int o = palette[i * 4] & 0xFF;
            int r = palette[i * 4 + 1] & 0xFF;
            int g = palette[i * 4 + 2] & 0xFF;
            int b = palette[i * 4 + 3] & 0xFF;
            colorsChanged |= o >= paletteSize || reds[o] != r || greens[o] != g || blues[o] != b;
            paletteSize = Math.max(paletteSize, o + 1);
            reds[o] = r;
            greens[o] = g;
            blues[o] = b;
        }
        boolean attributesChanged = false;
        for (int i = 0; i < Math.min(attrCount, ATTRIBUTES); i++) {
            int idx = attr[i * 2] & 0x3F;
            int v = attr[i * 2 + 1] & 0xFF;
            attributesChanged |= attributes[idx] != v;
            attributes[idx] = v;
        }
        if (attributesChanged && fmtBpp < 8) {
            convertAttributes(0, 0, width, height);
        }
        if ((colorsChanged || attributesChanged && fmtBpp < 8) && fmtBpp < 15) {
            markAll();
            flush();
        }
    }

    /** {@code PixelBuffer.convertAttributesToPalette}. */
    private void convertAttributes(int x, int y, int w, int h) {
        if (x < 0) {
            w += x;
            x = 0;
        }
        if (y < 0) {
            h += y;
            y = 0;
        }
        if (x + w > width) {
            w = width - x;
        }
        if (y + h > height) {
            h = height - y;
        }
        if (w <= 0 || h <= 0) {
            return;
        }
        int hi = colorIndex << 4;
        int extra = 0;
        boolean mask = false;
        if (special4bpp) {
            mask = (attributes[16] & 0x80) != 0;
            if (mask) {
                extra = (attributes[20] & 3) << 4;
            }
        }
        for (int j = 0; j < h; j++) {
            int base = (y + j) * width + x;
            for (int i = 0; i < w; i++) {
                int v = attributes[(attrScreen[base + i] | hi) & (ATTRIBUTES - 1)] & 0xFF;
                if (mask) {
                    v &= 0xCF;
                }
                pal[base + i] = (byte) (v | extra);
            }
        }
    }

    synchronized void setSpecialGraphicsBit(int value) {
        int ci = (value >> 8) & 3;
        boolean colorChanged = ci != colorIndex;
        colorIndex = ci;
        if (text) {
            textBlinking = (value & 1) != 0;
            dbeSwap = (value & 2) != 0;
            primaryOffset = TEXT_OFFSETS[(value >> 2) & 7];
            secondaryOffset = TEXT_OFFSETS[(value >> 5) & 7];
            if (!blinkRunning()) {
                blinkPhaseOn = false;
            }
            paintTextRect(0, 0, cellsW, cellsH);
        } else if (fmtBpp == 4 && colorChanged) {
            convertAttributes(0, 0, width, height);
            markAll();
        }
        flush();
    }

    private static final int[] TEXT_OFFSETS = {0, 512, 1024, 1536, 256, 768, 1280, 1792};

    // --- BitBlt ----------------------------------------------------------------------------------------------

    /** {@code BitBlt} ; {@code data} contient au moins {@code size} octets. */
    synchronized void bitBlt(int type, int fontHeight, int fontWidth, int x, int y, int w, int h, byte[] data, int size) {
        switch (type) {
            case BIT_BLT_COPY:
                bitBltImpl(x, y, w, h, fontHeight, fontWidth, data, size);
                break;
            case SPECIAL_BLT_BIT_4BPP:
                special4bpp = true;
                bitBltImpl(x, y, w, h, fontHeight, fontWidth, data, size);
                break;
            case 257:
            case 258:
            case 259:
            case 260:
            case 261:
            case 262:
            case 263:
            case TEXT_ASCII_ATTRIBUTE_COMBO:
                special4bpp = false;
                if (text) {
                    blitType = type;
                }
                bitBltImpl(x, y, w, h, fontHeight, fontWidth, data, size);
                break;
            default:
                return;
        }
        flush();
    }

    private void bitBltImpl(int x, int y, int w, int h, int fh, int fw, byte[] data, int size) {
        int bytesPerPixel = effBpp >> 3;
        int src = 0;
        if (y + h > height) {
            h -= y + h - height;
        }
        if (effBpp > 8) {
            for (int i = 0; i < h; i++) {
                int dst = (y + i) * width + x;
                for (int j = 0; j < w; j++) {
                    int p = data[src] & 0xFF;
                    p |= (data[src + 1] & 0xFF) << 8;
                    if (effBpp > 16) {
                        p |= (data[src + 2] & 0xFF) << 16;
                    }
                    if (x + j < width && dst >= 0 && dst < pixel.length) {
                        pixel[dst] = p;
                    }
                    dst++;
                    src += bytesPerPixel;
                }
            }
            invalidate(x, y, w, h);
        } else if (effBpp == 8) {
            if (text) {
                imageRect(x, y, w, h, fw, fh, data);
            } else if (fmtBpp == 4) {
                for (int i = 0; i < h; i++) {
                    int dst = (y + i) * width + x;
                    for (int j = w - 1; j > -1; j--) {
                        int v = data[src >> 1];
                        if ((j & 1) == 0) {
                            v >>= 4;
                        }
                        if (x + (w - 1 - j) < width) {
                            attrScreen[dst] = (byte) (v & 0xF);
                        }
                        dst++;
                        src++;
                    }
                }
                convertAttributes(x, y, w, h);
                invalidate(x, y, w, h);
            } else {
                int dst = y * width + x;
                for (int i = 0; i < h; i++) {
                    int n = Math.min(w, width - x);
                    if (n > 0) {
                        System.arraycopy(data, src, pal, dst, n);
                    }
                    dst += width;
                    src += w;
                }
                invalidate(x, y, w, h);
            }
        }
    }

    /** Stocke les cellules à leur emplacement écran pour les redessiner (curseur, clignotement, police). */
    private void imageRect(int x, int y, int w, int h, int fw, int fh, byte[] data) {
        boolean geometryChanged = (fw > 0 && fw != fontW) || (fh > 0 && fh != fontH);
        if (fw > 0 && fw != fontW) {
            cellsW = cellsW * fontW / fw;
            fontW = fw;
        }
        if (fh > 0 && fh != fontH) {
            cellsH = cellsH * fontH / fh;
            fontH = fh;
        }
        int columns = Math.max(0, Math.min(w, cellsW - x));
        int rows = Math.max(0, Math.min(h, cellsH - y));
        boolean fontChanged = false;
        if (blitType == TEXT_ASCII_ATTRIBUTE_COMBO) {
            attrTableValid = true;
            int cells = Math.min(cellsW * cellsH, TEXT_CELLS);
            for (int i = 0; i < cells; i++) {
                ascii[i] = data[2 * i];
                attrTable[i] = data[2 * i + 1];
            }
        } else {
            int off = 0;
            if ((blitType & 1) != 0) {
                copyTextPlane(ascii, x, y, w, columns, rows, data, off);
                off += w * h;
            }
            if ((blitType & 2) != 0) {
                attrTableValid = true;
                copyTextPlane(attrTable, x, y, w, columns, rows, data, off);
                off += w * h;
            }
            if ((blitType & 4) != 0) {
                System.arraycopy(data, off, font, 0, Math.min(data.length - off, FONT_BYTES));
                fontChanged = true;
            }
        }
        if (geometryChanged) {
            Arrays.fill(attrScreen, (byte) 0);
        }
        if (fontChanged || geometryChanged) {
            paintTextRect(0, 0, cellsW, cellsH);
        } else {
            paintTextRect(x, y, columns, rows);
        }
        if (geometryChanged) {
            convertAttributes(0, 0, width, height);
            markAll();
        }
    }

    private void copyTextPlane(byte[] table, int x, int y, int w, int columns, int rows, byte[] data, int off) {
        for (int row = 0; row < rows && columns > 0; row++) {
            int dst = (y + row) * cellsW + x;
            int len = Math.min(columns, TEXT_CELLS - dst);
            if (len <= 0) {
                break;
            }
            System.arraycopy(data, off + row * w, table, dst, len);
        }
    }

    private void paintTextRect(int x, int y, int w, int h) {
        int right = Math.min(x + w, Math.min(cellsW, (width + fontW - 1) / fontW));
        int bottom = Math.min(y + h, Math.min(cellsH, (height + fontH - 1) / fontH));
        for (int cy = y; cy < bottom; cy++) {
            for (int cx = x; cx < right; cx++) {
                int idx = cy * cellsW + cx;
                int ch = idx < TEXT_CELLS ? ascii[idx] & 0xFF : 0;
                int fg = 1;
                int bg = 0;
                if (attrTableValid && idx < TEXT_CELLS) {
                    int a = attrTable[idx] & 0xFF;
                    fg = a & 0xF;
                    bg = (a >> 4) & (textBlinking ? 7 : 0xF);
                    if (dbeSwap) {
                        fg &= 7;
                        ch += (a & 8) != 0 ? primaryOffset : secondaryOffset;
                    }
                    if (!blinkPhaseOn && textBlinking && (a & 0x80) != 0) {
                        fg = bg;
                    }
                }
                int cl = cx * fontW;
                int ct = cy * fontH;
                int glyphW = Math.min(fontW, width - cl);
                int glyphH = Math.min(fontH, height - ct);
                for (int row = 0; row < glyphH; row++) {
                    int g = glyphRow(ch, row);
                    boolean cursor = !blinkPhaseOn && cursorX == cx && cursorY == cy
                            && row >= startLine && row <= stopLine;
                    int dst = (ct + row) * width + cl;
                    for (int col = 0; col < glyphW; col++) {
                        attrScreen[dst + col] = (byte) (cursor || ((g >> (fontW - 1 - col)) & 1) != 0 ? fg : bg);
                    }
                }
            }
        }
        int px = x * fontW;
        int py = y * fontH;
        int pw = (right - x) * fontW;
        int ph = (bottom - y) * fontH;
        convertAttributes(px, py, pw, ph);
        invalidate(px, py, pw, ph);
    }

    private int glyphRow(int ch, int row) {
        int i = ch * 32 + row;
        return i >= 0 && i < FONT_BYTES ? font[i] : 0;
    }

    // --- EnhanceBitBlt ---------------------------------------------------------------------------------------

    /**
     * {@code EnhanceBitBlt} : tuiles {@code tileW}×{@code tileH} désignées par les masques ({@code low[i]} bits
     * 0..31, {@code high[i]} bits 32..63 de la rangée de tuiles {@code i}) ; {@code type} sans le drapeau
     * « nouvelle image » : 496 brut, 498 compressé (RLE par plan), 499 4 bits.
     */
    synchronized void enhanceBitBlt(int type, int tileW, int tileH, int tripletCode, int repeatCode, int[] low,
            int[] high, byte[] data, int size) {
        int t = type & ~NEW_FRAME_FLAG & 0xFFFF;
        switch (t) {
            case ENHANCE:
                enhanceRaw(tileW, tileH, low, high, data);
                break;
            case ENHANCE_HLC:
                enhanceHlc(tileW, tileH, tripletCode, repeatCode, low, high, data);
                break;
            case SPECIAL_BLT_BIT_4BPP:
                enhance4bpp(tileW, tileH, low, high, data);
                break;
            default:
                return;
        }
        flush();
    }

    private static int shiftOf(int n) {
        int s = 1;
        while (n >> s != 0) {
            s++;
        }
        return s - 1;
    }

    private static int tilesFor(int extent, int tile) {
        int n = extent / tile;
        if (extent % tile != 0) {
            n++;
        }
        return Math.min(n, MAX_TILES);
    }

    private static boolean tileSet(int[] low, int[] high, int row, int col) {
        return col < 32 ? (low[row] & 1 << col) != 0 : (high[row] & 1 << col - 32) != 0;
    }

    private void enhanceRaw(int tw, int th, int[] low, int[] high, byte[] data) {
        if (tw <= 0 || th <= 0) {
            return;
        }
        int sx = shiftOf(tw);
        int sy = shiftOf(th);
        int tilesX = tilesFor(width, tw);
        int tilesY = tilesFor(height, th);
        int bpp = effBpp >> 3;
        int src = 0;
        int minC = Integer.MAX_VALUE;
        int maxC = Integer.MIN_VALUE;
        int firstR = Integer.MIN_VALUE;
        int lastR = 0;
        for (int i = 0; i < tilesY; i++) {
            for (int j = 0; j < tilesX; j++) {
                if (!tileSet(low, high, i, j)) {
                    continue;
                }
                if (firstR == Integer.MIN_VALUE) {
                    firstR = i;
                }
                lastR = i;
                minC = Math.min(minC, j);
                maxC = Math.max(maxC, j);
                int y0 = i << sy;
                int x0 = j << sx;
                for (int k = 0; k < th; k++) {
                    if (k + y0 < height) {
                        int idx = (y0 + k) * width + x0;
                        for (int c = 0; c < tw; c++) {
                            if (c + x0 < width) {
                                if (effBpp > 8) {
                                    int p = data[src] & 0xFF;
                                    p |= (data[src + 1] & 0xFF) << 8;
                                    if (effBpp > 16) {
                                        p |= (data[src + 2] & 0xFF) << 16;
                                    }
                                    pixel[idx] = p;
                                } else {
                                    pal[idx] = data[src];
                                }
                                idx++;
                            }
                            src += bpp;
                        }
                    } else {
                        src += tw * bpp;
                    }
                }
            }
        }
        invalidateTiles(minC, maxC, firstR, lastR, sx, sy);
    }

    private void invalidateTiles(int minC, int maxC, int firstR, int lastR, int sx, int sy) {
        if (minC == Integer.MAX_VALUE) {
            return;
        }
        int x0 = minC << sx;
        int y0 = firstR << sy;
        int x1 = Math.min((maxC + 1) << sx, width);
        int y1 = Math.min((lastR + 1) << sy, height);
        invalidate(x0, y0, x1 - x0, y1 - y0);
    }

    /** État d'un flux RLE d'un plan de couleur (compteur de répétitions restant, valeur courante). */
    private static final class Rle {
        private final byte[] data;
        private int pos;
        private int left;
        private int value;
        private final int triplet;
        private final int repeat;

        Rle(byte[] data, int pos, int triplet, int repeat) {
            this.data = data;
            this.pos = pos;
            this.triplet = triplet;
            this.repeat = repeat;
        }

        int next() {
            if (left < 1) {
                int b = data[pos++] & 0xFF;
                if (b == triplet) {
                    left = 3;
                    b = data[pos++] & 0xFF;
                } else if (b == repeat) {
                    int c = data[pos++] & 0xFF;
                    if (c == 1) {
                        left = 1;
                        b = triplet;
                    } else if (c == 0) {
                        left = 1;
                        b = repeat;
                    } else {
                        left = c + 1;
                        b = data[pos++] & 0xFF;
                    }
                } else {
                    left = 1;
                }
                value = b;
            }
            left--;
            return value;
        }
    }

    private void enhanceHlc(int tw, int th, int trip, int rep, int[] low, int[] high, byte[] data) {
        if (tw <= 0 || th <= 0) {
            return;
        }
        int sx = shiftOf(tw);
        int sy = shiftOf(th);
        int tilesX = tilesFor(width, tw);
        int tilesY = tilesFor(height, th);
        Rle p0;
        Rle p1 = null;
        Rle p2 = null;
        if (effBpp > 8) {
            int len0 = le32(data, 0);
            int len1 = le32(data, 4);
            int pos = 8;
            if (effBpp > 16) {
                pos = 12;
            }
            int a = pos;
            int b = a + len0;
            p0 = new Rle(data, a, trip, rep);
            p1 = new Rle(data, b, trip, rep);
            if (effBpp > 16) {
                p2 = new Rle(data, b + len1, trip, rep);
            }
        } else {
            p0 = new Rle(data, 0, trip, rep);
        }
        int minC = Integer.MAX_VALUE;
        int maxC = Integer.MIN_VALUE;
        int firstR = Integer.MIN_VALUE;
        int lastR = 0;
        for (int i = 0; i < tilesY; i++) {
            for (int j = 0; j < tilesX; j++) {
                if (!tileSet(low, high, i, j)) {
                    continue;
                }
                if (firstR == Integer.MIN_VALUE) {
                    firstR = i;
                }
                lastR = i;
                minC = Math.min(minC, j);
                maxC = Math.max(maxC, j);
                int y0 = i << sy;
                int x0 = j << sx;
                for (int k = 0; k < th; k++) {
                    int idx = (y0 + k) * width + x0;
                    for (int c = 0; c < tw; c++) {
                        int v0 = p0.next();
                        int v1 = 0;
                        int v2 = 0;
                        if (effBpp > 8) {
                            v1 = p1.next();
                            if (effBpp > 16) {
                                v2 = p2.next();
                            }
                        }
                        if (k + y0 < height && c + x0 < width) {
                            if (effBpp > 8) {
                                pixel[idx] = v2 << 16 | v1 << 8 | v0;
                            } else {
                                pal[idx] = (byte) v0;
                            }
                        }
                        idx++;
                    }
                }
            }
        }
        invalidateTiles(minC, maxC, firstR, lastR, sx, sy);
    }

    private static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | (b[o + 1] & 0xFF) << 8 | (b[o + 2] & 0xFF) << 16 | (b[o + 3] & 0xFF) << 24;
    }

    private void enhance4bpp(int tw, int th, int[] low, int[] high, byte[] data) {
        if (tw <= 0 || th <= 0) {
            return;
        }
        int sx = shiftOf(tw);
        int sy = shiftOf(th);
        int tilesX = tilesFor(width, tw);
        int tilesY = tilesFor(height, th);
        special4bpp = true;
        int src = 0;
        int minC = Integer.MAX_VALUE;
        int maxC = Integer.MIN_VALUE;
        int firstR = Integer.MIN_VALUE;
        int lastR = 0;
        for (int i = 0; i < tilesY; i++) {
            for (int j = 0; j < tilesX; j++) {
                if (!tileSet(low, high, i, j)) {
                    continue;
                }
                if (firstR == Integer.MIN_VALUE) {
                    firstR = i;
                }
                lastR = i;
                minC = Math.min(minC, j);
                maxC = Math.max(maxC, j);
                int y0 = i << sy;
                int x0 = j << sx;
                for (int k = 0; k < th; k++) {
                    if (k + y0 < height) {
                        int idx = (y0 + k) * width + x0;
                        for (int c = 0; c < tw; c++) {
                            int v = data[src >> 1];
                            if ((c & 1) != 0) {
                                v >>= 4;
                            }
                            if (c + x0 < width) {
                                attrScreen[idx] = (byte) (v & 0xF);
                                idx++;
                            }
                            src++;
                        }
                    } else {
                        src += tw;
                    }
                }
            }
        }
        if (minC != Integer.MAX_VALUE) {
            int x0 = minC << sx;
            int y0 = firstR << sy;
            int w = Math.min(((maxC << sx) - x0) + tw, width - x0);
            int h = Math.min(((lastR << sy) - y0) + th, height - y0);
            convertAttributes(x0, y0, w, h);
            invalidate(x0, y0, w, h);
        }
    }

    // --- curseur et clignotement --------------------------------------------------------------------------

    /** {@code SetTextCursor} (cellules). */
    synchronized void setTextCursor(int x, int y, int start, int stop) {
        if (!text) {
            return;
        }
        if (start > stop) {
            int s = start;
            start = stop;
            stop = s;
        }
        if (!(x < cellsW && y < cellsH && (start == stop || stop < fontH))) {
            return;
        }
        int previousX = cursorX;
        int previousY = cursorY;
        if (!blinkRunning()) {
            blinkPhaseOn = false;
        }
        startLine = start;
        stopLine = stop;
        cursorX = start == stop ? -1 : x;
        cursorY = start == stop ? -1 : y;
        if (previousX >= 0 && (previousX != cursorX || previousY != cursorY)) {
            paintTextRect(previousX, previousY, 1, 1);
        }
        if (cursorX >= 0) {
            paintTextRect(cursorX, cursorY, 1, 1);
        }
        flush();
    }

    private boolean blinkRunning() {
        return text && (textBlinking || cursorX >= 0);
    }

    /** Un cycle de clignotement (toutes les 500 ms). */
    synchronized void toggleBlink() {
        if (blinkRunning()) {
            blinkPhaseOn = !blinkPhaseOn;
            if (textBlinking) {
                paintTextRect(0, 0, cellsW, cellsH);
            } else {
                paintTextRect(cursorX, cursorY, 1, 1);
            }
            flush();
        }
    }

    // --- sortie ----------------------------------------------------------------------------------------------

    private void markAll() {
        invalidate(0, 0, width, height);
    }

    private void invalidate(int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        if (x < 0) {
            w += x;
            x = 0;
        }
        if (y < 0) {
            h += y;
            y = 0;
        }
        int r = Math.min(x + w, width);
        int b = Math.min(y + h, height);
        if (r <= x || b <= y) {
            return;
        }
        if (dirty) {
            dl = Math.min(dl, x);
            dt = Math.min(dt, y);
            dr = Math.max(dr, r);
            db = Math.max(db, b);
        } else {
            dirty = true;
            dl = x;
            dt = y;
            dr = r;
            db = b;
        }
    }

    private int argb(int idx) {
        if (effBpp > 8) {
            int p = pixel[idx];
            switch (fmtBpp) {
                case 15: {
                    int r = (p >> 10) & 31;
                    int g = (p >> 5) & 31;
                    int b = p & 31;
                    return 0xFF000000 | (r << 3 | r >> 2) << 16 | (g << 3 | g >> 2) << 8 | (b << 3 | b >> 2);
                }
                case 16: {
                    int r = (p >> 11) & 31;
                    int g = (p >> 5) & 63;
                    int b = p & 31;
                    return 0xFF000000 | (r << 3 | r >> 2) << 16 | (g << 2 | g >> 4) << 8 | (b << 3 | b >> 2);
                }
                default:
                    return 0xFF000000 | p & 0xFFFFFF;
            }
        }
        int i = pal[idx] & 0xFF;
        if (i >= paletteSize) {
            return 0xFF000000;
        }
        return 0xFF000000 | reds[i] << 16 | greens[i] << 8 | blues[i];
    }

    /** Convertit la zone sale, la compare à ce qui a été émis et n'envoie que la boîte englobante modifiée. */
    private void flush() {
        if (!dirty) {
            return;
        }
        dirty = false;
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = -1;
        int maxY = -1;
        for (int y = dt; y < db; y++) {
            int base = y * width;
            for (int x = dl; x < dr; x++) {
                int v = argb(base + x);
                if (shown[base + x] != v) {
                    shown[base + x] = v;
                    if (x < minX) {
                        minX = x;
                    }
                    if (x > maxX) {
                        maxX = x;
                    }
                    if (y < minY) {
                        minY = y;
                    }
                    maxY = y;
                }
            }
        }
        if (maxX < 0) {
            return;
        }
        int w = maxX - minX + 1;
        int h = maxY - minY + 1;
        int[] block = new int[w * h];
        for (int y = 0; y < h; y++) {
            System.arraycopy(shown, (minY + y) * width + minX, block, y * w, w);
        }
        sink.onBlock(minX, minY, w, h, block);
    }
}
