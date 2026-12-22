/*
 * Portage Java du décodeur vidéo « DVC » de la console distante HP iLO 2, d'après
 * ILO2Remastered (ilo2/dvc.py) et recoupé avec la classe com.hp.ilo2.remcons.cim de l'applet
 * rc175p11.jar (firmware iLO 2 2.33).
 *
 * MIT License
 *
 * Copyright (c) 2026 Davide Patrone
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package eu.lerenard.ilo.core.kvm.dvc;

import eu.lerenard.ilo.core.kvm.FrameSink;

/**
 * Décodeur DVC : machine à 48 états consommant des bits (LSB d'abord, champs inversés), avec un
 * cache LRU de 17 couleurs. Indépendant du transport : on lui passe les octets déjà déchiffrés,
 * un par un. Les blocs de 16×16 pixels terminés sont livrés à {@link FrameSink#onBlock}.
 *
 * <p>La structure suit volontairement l'original (états numérotés, mêmes noms) pour pouvoir être
 * comparée ligne à ligne au code décompilé. Un décodeur n'est pas thread-safe : un seul thread de
 * lecture l'alimente.
 */
public final class DvcDecoder {
    /** Actions que le décodeur ne peut pas exécuter seul (elles passent par la connexion). */
    public interface Control {
        /** Demande à la console un rafraîchissement complet (envoi de {@code ESC [ ~}). */
        void requestRefresh();

        /** Commande 9 du firmware : régénérer les clés RC4 des deux sens. */
        void changeKey();
    }

    static final int RESET = 0;
    static final int START = 1;
    static final int PIXELS = 2;
    static final int PIXLRU1 = 3;
    static final int PIXLRU0 = 4;
    static final int PIXCODE1 = 5;
    static final int PIXCODE2 = 6;
    static final int PIXCODE3 = 7;
    static final int PIXGREY = 8;
    static final int PIXRGBR = 9;
    static final int PIXRPT = 10;
    static final int PIXRPT1 = 11;
    static final int PIXRPTSTD1 = 12;
    static final int PIXRPTSTD2 = 13;
    static final int PIXRPTNSTD = 14;
    static final int CMD = 15;
    static final int CMD0 = 16;
    static final int MOVEXY0 = 17;
    static final int EXTCMD = 18;
    static final int CMDX = 19;
    static final int MOVESHORTX = 20;
    static final int MOVELONGX = 21;
    static final int BLKRPT = 22;
    static final int EXTCMD1 = 23;
    static final int FIRMWARE = 24;
    static final int EXTCMD2 = 25;
    static final int MODE0 = 26;
    static final int TIMEOUT = 27;
    static final int BLKRPT1 = 28;
    static final int BLKRPTSTD = 29;
    static final int BLKRPTNSTD = 30;
    static final int PIXFAN = 31;
    static final int PIXCODE4 = 32;
    static final int PIXDUP = 33;
    static final int BLKDUP = 34;
    static final int PIXCODE = 35;
    static final int PIXSPEC = 36;
    static final int EXIT = 37;
    static final int LATCHED = 38;
    static final int MOVEXY1 = 39;
    static final int MODE1 = 40;
    static final int PIXRGBG = 41;
    static final int PIXRGBB = 42;
    static final int HUNT = 43;
    static final int PRINT0 = 44;
    static final int PRINT1 = 45;
    static final int CORP = 46;
    static final int MODE2 = 47;
    static final int STATES = 48;

    private static final int[] BITS_TO_READ = {
        0, 1, 1, 1, 1, 1, 2, 3, 4, 4, 1, 1, 3, 3, 8, 1, 1, 7, 1, 1,
        3, 7, 1, 1, 8, 1, 7, 0, 1, 3, 7, 1, 4, 0, 0, 0, 1, 0, 1, 7,
        7, 4, 4, 1, 8, 8, 1, 4};

    private static final int[] NEXT_0 = {
        1, 2, 31, 2, 2, 10, 10, 10, 10, 41, 2, 33, 2, 2, 2, 16, 19, 39,
        22, 20, 1, 1, 34, 25, 46, 26, 40, 1, 29, 1, 1, 36, 10, 2, 1, 35,
        8, 37, 38, 1, 47, 42, 10, 43, 45, 45, 1, 1};

    private static final int[] NEXT_1_INITIAL = {
        1, 15, 3, 11, 11, 10, 10, 10, 10, 41, 11, 12, 2, 2, 2, 17, 18, 39,
        23, 21, 1, 1, 28, 24, 46, 27, 40, 1, 30, 1, 1, 35, 10, 2, 1, 35,
        9, 37, 38, 1, 47, 42, 10, 0, 45, 45, 24, 1};

    private static final int[] GETMASK = {0, 1, 3, 7, 15, 31, 63, 127, 255};

    private static final int[] REVERSAL = new int[256];
    private static final int[] LEFT = new int[256];
    private static final int[] RIGHT = new int[256];
    /** 12 bits RGB444 → 0xRRGGBB (chaque quartet est répliqué : n * 17). */
    private static final int[] COLOR_REMAP = new int[4096];

    static {
        for (int n = 0; n < 256; n++) {
            int first = 8;
            int last = 8;
            int v = n;
            int rev = 0;
            for (int i = 0; i < 8; i++) {
                rev <<= 1;
                if ((v & 1) == 1) {
                    if (first > i) {
                        first = i;
                    }
                    rev |= 1;
                    last = 7 - i;
                }
                v >>= 1;
            }
            REVERSAL[n] = rev;
            RIGHT[n] = first;
            LEFT[n] = last;
        }
        for (int n = 0; n < 4096; n++) {
            COLOR_REMAP[n] = (n & 0xF00) * 4352 + (n & 0xF0) * 272 + (n & 0xF) * 17;
        }
    }

    private final FrameSink sink;
    private final Control control;
    /** Copie par instance : l'original modifie sa table (case 31) en variable statique. */
    private final int[] next1 = NEXT_1_INITIAL.clone();

    private int ccActive;
    private final int[] ccColor = new int[17];
    private final int[] ccUsage = new int[17];
    private final int[] ccBlock = new int[17];

    private int pixelCount;
    private int sizeX;
    private int sizeY;
    private int yClipped;
    private int lastX;
    private int lastY;
    private int newX;
    private int newY;
    private int lastColor;
    private int ibAcc;
    private int ibBcnt;
    private int zeroCount;
    private int state = RESET;
    private int nextState = RESET;
    private int pixcode = LATCHED;
    private int code;
    private final int[] block = new int[256];
    private int red;
    private int green;
    private int blue;
    private int fatalCount;
    private int printChan;
    private final StringBuilder printString = new StringBuilder();
    private long countBytes;
    /** Premier paramètre de la commande firmware en cours (seul lu par l'original : cmd_p_buff[0]). */
    private int cmdParam0;
    private int cmdCount;
    private int cmdLast;
    private long timeoutCount = -1;
    private boolean videoDetected;
    private int screenX = 1;
    private int screenY = 1;
    private long[] stateVisits;

    public DvcDecoder(FrameSink sink, Control control) {
        this.sink = sink;
        this.control = control;
    }

    /** Active le comptage des visites d'états (tests de couverture). */
    void trackStates() {
        stateVisits = new long[STATES];
    }

    long[] stateVisits() {
        return stateVisits;
    }

    /** Largeur annoncée par le dernier MODE2 (640 sans signal, comme l'applet). */
    public int screenWidth() {
        return screenX;
    }

    /** Hauteur annoncée par le dernier MODE2 (100 sans signal, comme l'applet). */
    public int screenHeight() {
        return screenY;
    }

    public boolean videoDetected() {
        return videoDetected;
    }

    public void feed(byte[] buf, int off, int len) {
        for (int i = off; i < off + len; i++) {
            feed(buf[i] & 0xFF);
        }
    }

    /** Un octet du flux DVC, déjà déchiffré. */
    public void feed(int b) {
        int status = processBits(b & 0xFF);
        if (status != 0) {
            state = LATCHED;
            nextState = LATCHED;
            fatalCount = 0;
            control.requestRefresh();
        }
    }

    // ---- cache de couleurs -------------------------------------------------------------

    private static int pixcodeFor(int active) {
        if (active < 2) {
            return LATCHED;
        }
        if (active == 2) {
            return PIXLRU0;
        }
        if (active == 3) {
            return PIXCODE1;
        }
        if (active < 6) {
            return PIXCODE2;
        }
        if (active < 10) {
            return PIXCODE3;
        }
        return PIXCODE4;
    }

    private void cacheReset() {
        ccActive = 0;
    }

    private boolean cacheLru(int color) {
        int active = ccActive;
        int idx = 0;
        boolean hit = false;
        for (int i = 0; i < active; i++) {
            if (color == ccColor[i]) {
                idx = i;
                hit = true;
                break;
            }
            if (ccUsage[i] == active - 1) {
                idx = i;
            }
        }
        int usageAtIdx = ccUsage[idx];
        if (!hit) {
            if (active < 17) {
                idx = active;
                usageAtIdx = active;
                active++;
                ccActive = active;
                pixcode = pixcodeFor(active);
                next1[PIXFAN] = pixcode;
            }
            ccColor[idx] = color;
        }
        ccBlock[idx] = 1;
        for (int i = 0; i < active; i++) {
            if (ccUsage[i] < usageAtIdx) {
                ccUsage[i]++;
            }
        }
        ccUsage[idx] = 0;
        return hit;
    }

    private int cacheFind(int n) {
        int active = ccActive;
        for (int i = 0; i < active; i++) {
            if (n == ccUsage[i]) {
                int color = ccColor[i];
                for (int k = 0; k < active; k++) {
                    if (ccUsage[k] < n) {
                        ccUsage[k]++;
                    }
                }
                ccUsage[i] = 0;
                ccBlock[i] = 1;
                return color;
            }
        }
        return -1;
    }

    private void cachePrune() {
        int n = ccActive;
        int i = 0;
        while (i < n) {
            if (ccBlock[i] == 0) {
                n--;
                ccBlock[i] = ccBlock[n];
                ccColor[i] = ccColor[n];
                ccUsage[i] = ccUsage[n];
                continue;
            }
            ccBlock[i]--;
            i++;
        }
        ccActive = n;
        pixcode = pixcodeFor(n);
        next1[PIXFAN] = pixcode;
    }

    // ---- sortie des blocs ----------------------------------------------------------------

    private void nextBlock(int n) {
        boolean active = videoDetected;
        if (pixelCount != 0 && yClipped > 0 && lastY == sizeY) {
            int fill = COLOR_REMAP[0];
            for (int i = yClipped; i < 256; i++) {
                block[i] = fill;
            }
        }
        pixelCount = 0;
        nextState = START;
        int x = lastX * 16;
        int y = lastY * 16;
        while (n != 0) {
            if (active) {
                int[] argb = new int[256];
                for (int i = 0; i < 256; i++) {
                    argb[i] = 0xFF000000 | block[i];
                }
                sink.onBlock(x, y, 16, 16, argb);
            }
            x += 16;
            lastX++;
            if (lastX >= sizeX) {
                break;
            }
            n--;
        }
    }

    // ---- accumulateur de bits ------------------------------------------------------------

    private void addBits(int c) {
        ibAcc |= c << ibBcnt;
        ibBcnt += 8;
        zeroCount += RIGHT[c];
        if (zeroCount > 30) {
            nextState = HUNT;
            state = HUNT;
            return;
        }
        if (c != 0) {
            zeroCount = LEFT[c];
        }
    }

    private void getBits(int n) {
        if (n == 1) {
            code = ibAcc & 1;
            ibAcc >>= 1;
            ibBcnt--;
            return;
        }
        if (n == 0) {
            return;
        }
        int v = ibAcc & GETMASK[n];
        ibBcnt -= n;
        ibAcc >>= n;
        v = REVERSAL[v];
        code = v >> (8 - n);
    }

    // ---- boucle principale ---------------------------------------------------------------

    private int processBits(int c) {
        addBits(c);
        countBytes++;
        int result = 0;
        while (result == 0) {
            int need = BITS_TO_READ[state];
            if (need > ibBcnt) {
                return 0;
            }
            getBits(need);
            if (stateVisits != null) {
                stateVisits[state]++;
            }
            nextState = code == 0 ? NEXT_0[state] : next1[state];
            boolean broke = false;

            switch (state) {
                case PIXLRU1:
                case PIXLRU0:
                case PIXCODE1:
                case PIXCODE2:
                case PIXCODE3:
                case PIXCODE4: {
                    if (ccActive == 1) {
                        code = ccUsage[0];
                    } else if (state == PIXLRU0) {
                        code = 0;
                    } else if (state == PIXLRU1) {
                        code = 1;
                    } else if (code != 0) {
                        code++;
                    }
                    int color = cacheFind(code);
                    if (color == -1) {
                        nextState = LATCHED;
                    } else {
                        lastColor = COLOR_REMAP[color];
                        if (pixelCount >= 256) {
                            nextState = LATCHED;
                        } else {
                            block[pixelCount++] = lastColor;
                        }
                    }
                    break;
                }
                case PIXRPTSTD1: {
                    if (code == 7) {
                        nextState = PIXRPTNSTD;
                    } else if (code == 6) {
                        nextState = PIXRPTSTD2;
                    } else {
                        code += 2;
                        broke = !repeatPixels(code);
                    }
                    break;
                }
                case PIXRPTSTD2:
                case PIXRPTNSTD: {
                    if (state == PIXRPTSTD2) {
                        code += 8;
                    }
                    broke = !repeatPixels(code);
                    break;
                }
                case PIXDUP: {
                    if (pixelCount >= 256) {
                        nextState = LATCHED;
                    } else {
                        block[pixelCount++] = lastColor;
                    }
                    break;
                }
                case PIXCODE:
                    nextState = pixcode;
                    break;
                case PIXRGBR:
                    red = code << 8;
                    break;
                case PIXRGBG:
                    green = code << 4;
                    break;
                case PIXGREY:
                case PIXRGBB: {
                    if (state == PIXGREY) {
                        red = code << 8;
                        green = code << 4;
                    }
                    blue = code;
                    int color = red | green | blue;
                    if (cacheLru(color)) {
                        nextState = LATCHED;
                    } else {
                        lastColor = COLOR_REMAP[color];
                        if (pixelCount >= 256) {
                            nextState = LATCHED;
                        } else {
                            block[pixelCount++] = lastColor;
                        }
                    }
                    break;
                }
                case MOVEXY0:
                case MODE0:
                    newX = code;
                    if (state == MOVEXY0 && newX > sizeX) {
                        newX = 0;
                    }
                    break;
                case MOVEXY1:
                    newY = code & 0x7F;
                    lastX = newX;
                    lastY = newY;
                    if (lastY > sizeY) {
                        lastY = 0;
                    }
                    break;
                case MOVESHORTX:
                    code = lastX + code + 1;
                    lastX = code & 0x7F;
                    if (lastX > sizeX) {
                        lastX = 0;
                    }
                    break;
                case MOVELONGX:
                    lastX = code & 0x7F;
                    if (lastX > sizeX) {
                        lastX = 0;
                    }
                    break;
                case TIMEOUT:
                    if (timeoutCount == countBytes - 1) {
                        nextState = LATCHED;
                    }
                    if ((ibBcnt & 7) != 0) {
                        getBits(ibBcnt & 7);
                    }
                    timeoutCount = countBytes;
                    break;
                case FIRMWARE:
                    if (cmdCount == 1) {
                        cmdParam0 = cmdLast;
                    }
                    cmdCount++;
                    cmdLast = code;
                    break;
                case CORP:
                    if (code == 0) {
                        firmwareCommand();
                    }
                    break;
                case PRINT0:
                    printChan = code;
                    printString.setLength(0);
                    break;
                case PRINT1:
                    if (code != 0) {
                        printString.append((char) code);
                    } else {
                        if (printChan == 1 || printChan == 2) {
                            sink.onStatus(Integer.toString(2 + printChan), printString.toString());
                        } else if (printChan == 4) {
                            sink.onStatus("text", printString.toString());
                        }
                        nextState = START;
                    }
                    break;
                case RESET:
                    cacheReset();
                    pixelCount = 0;
                    lastX = 0;
                    lastY = 0;
                    red = 0;
                    green = 0;
                    blue = 0;
                    fatalCount = 0;
                    timeoutCount = -1;
                    cmdCount = 0;
                    break;
                case LATCHED:
                    if (fatalCount == 11680) {
                        control.requestRefresh();
                    }
                    fatalCount++;
                    if (fatalCount == 120000) {
                        control.requestRefresh();
                    }
                    if (fatalCount == 12000000) {
                        control.requestRefresh();
                        fatalCount = 41;
                    }
                    break;
                case BLKDUP:
                    nextBlock(1);
                    break;
                case BLKRPTSTD:
                    code += 2;
                    nextBlock(code);
                    break;
                case BLKRPTNSTD:
                    nextBlock(code);
                    break;
                case MODE1:
                    sizeX = newX;
                    sizeY = code;
                    break;
                case MODE2:
                    lastX = 0;
                    lastY = 0;
                    pixelCount = 0;
                    cacheReset();
                    screenX = sizeX * 16;
                    screenY = sizeY * 16 + code;
                    videoDetected = screenX != 0 && screenY != 0;
                    yClipped = code > 0 ? 256 - 16 * code : 0;
                    if (!videoDetected) {
                        sink.onStatus("text", "No Video");
                        screenX = 640;
                        screenY = 100;
                    } else {
                        sink.onResize(screenX, screenY);
                    }
                    break;
                case HUNT:
                    if (nextState != state) {
                        ibBcnt = 0;
                        ibAcc = 0;
                        zeroCount = 0;
                        countBytes = 0;
                    }
                    break;
                case EXIT:
                    return 1;
                default:
                    // START, PIXELS, PIXRPT, PIXRPT1, BLKRPT, BLKRPT1, PIXFAN, PIXSPEC, CMD, CMD0,
                    // EXTCMD, CMDX, EXTCMD1, EXTCMD2 : simple aiguillage par l'état suivant.
                    break;
            }

            if (!broke && nextState == PIXELS && pixelCount == 256) {
                nextBlock(1);
                cachePrune();
            }

            if (state == nextState && state != HUNT && state != LATCHED && state != PRINT1) {
                // Machine bloquée : l'original abandonne avec le statut 6 (resynchronisation).
                return 6;
            }
            state = nextState;
        }
        return result;
    }

    /** Répète le dernier pixel {@code n} fois ; faux (et LATCHED) si le bloc déborde. */
    private boolean repeatPixels(int n) {
        for (int i = 0; i < n; i++) {
            if (pixelCount >= 256) {
                nextState = LATCHED;
                return false;
            }
            block[pixelCount++] = lastColor;
        }
        return true;
    }

    private void firmwareCommand() {
        switch (cmdLast) {
            case 1:
                nextState = EXIT;
                break;
            case 2:
                nextState = PRINT0;
                break;
            case 3: {
                int fps = cmdCount != 0 ? cmdParam0 : 0;
                sink.onStatus("framerate", Integer.toString(fps));
                break;
            }
            case 6:
                sink.onStatus("text", "Video suspended");
                screenX = 640;
                screenY = 100;
                break;
            case 9:
                if ((ibBcnt & 7) != 0) {
                    getBits(ibBcnt & 7);
                }
                control.changeKey();
                break;
            case 10:
                sink.onSeized();
                break;
            default:
                // 4, 5 : sans effet ; 7, 8 : lancement/arrêt de Terminal Services, sans objet ici.
                break;
        }
        cmdCount = 0;
    }
}
