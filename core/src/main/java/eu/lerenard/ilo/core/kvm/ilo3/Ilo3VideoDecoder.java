/*
 * Comportement inspiré de Firstlight (Copyright 2026 Benjamin Dittmaier, Apache-2.0, https://github.com/ThatIsCraZy/Firstlight)
 * et vérifié contre l'applet Java de l'iLO 3. Voir THIRD_PARTY_NOTICES.md et docs/protocol-ilo3.md.
 */
package eu.lerenard.ilo.core.kvm.ilo3;

/**
 * Décodeur vidéo « DVC » du canal KVM d'un iLO 3 (protocole IRC v1). Machine à 48 états alimentée octet par
 * octet ; les champs sont lus bit par bit, le bit le moins significatif de chaque octet en premier, chaque
 * champ étant ensuite renversé (le premier bit reçu devient le bit de poids fort du champ).
 *
 * <p>Comportement vérifié contre l'applet Java officielle de l'iLO 3 (intgapp3_231.jar, firmware 1.94),
 * classe {@code cim} : tables d'états, cache de couleurs LRU à 17 entrées, commandes firmware, resynchronisation
 * sur plus de 30 bits à zéro. Particularité de l'iLO 3 par rapport à l'iLO 2 : la profondeur de couleur (5 à 2 bits
 * par composante) est annoncée par le flux et un mode « demi-hauteur » (blocs de 16×8) existe au-delà de
 * 1616 pixels de large.
 *
 * <p>Le décodeur ne déchiffre pas lui-même : {@link #feed} applique le masque du {@link Ilo3Crypto.Direction}
 * fourni octet par octet, car l'activation du chiffrement prend effet à l'octet suivant la commande.
 */
final class Ilo3VideoDecoder {
    /** Événements produits pendant le décodage, appelés depuis le thread qui appelle {@link #feed}. */
    interface Events {
        /** Nouvelle taille d'écran (vidéo détectée). L'ancien contenu est perdu. */
        void onResize(int width, int height);

        /** Plus de signal vidéo (mode 0×0). */
        void onNoVideo();

        /** Bloc rogné de pixels ARGB, emprunté pour la durée de l'appel. */
        void onBlock(int x, int y, int w, int h, int[] argb);

        /** Effacement de l'écran (noir) à la taille courante. */
        void onClear();

        /** Le firmware demande l'envoi de l'enregistrement {@code 0c 00} (commande 16). */
        void onAckRequested();

        /** Le décodeur demande un rafraîchissement complet (enregistrement {@code 05 00}). */
        void onRefreshRequested();

        /** Mode de chiffrement du flux vidéo (0 à 3), annoncé par la commande 12 ou 13. */
        void onCipher(int mode);

        /** En-tête de flux (commande 13). */
        void onHeader(int bitsPerColor, int cipher, int licenseBits, int flags);

        void onPower(boolean on);

        void onFrameRate(int fps);

        /** Texte envoyé par le firmware : canal 1 ou 2 = champs d'état, 3 = journal, 4 = message. */
        void onPrint(int channel, String text);

        /** Notification « seize » du firmware (commande 10). */
        void onSeize();

        /** Le firmware a demandé la sortie du décodeur (commande 1). */
        void onExit();
    }

    private static final int BLOCK_WIDTH = 16;
    private static final int MAX_PRINT = 4096;

    private static final int[] BITS_TO_READ_INIT = {
        0, 1, 1, 1, 1, 1, 2, 3, 5, 5, 1, 1, 3, 3, 8, 1, 1, 7, 1, 1, 3, 7, 1, 1, 8, 1, 7, 0, 1, 3, 7, 1, 4, 0, 0, 0,
        1, 0, 1, 7, 7, 5, 5, 1, 8, 8, 1, 4
    };
    private static final int[] NEXT_0 = {
        1, 2, 31, 2, 2, 10, 10, 10, 10, 41, 2, 33, 2, 2, 2, 16, 19, 39, 22, 20, 1, 1, 34, 25, 46, 26, 40, 1, 29, 1, 1,
        36, 10, 2, 1, 35, 8, 37, 38, 1, 47, 42, 10, 43, 45, 45, 1, 1
    };
    private static final int[] NEXT_1_INIT = {
        1, 15, 3, 11, 11, 10, 10, 10, 10, 41, 11, 12, 2, 2, 2, 17, 18, 39, 23, 21, 1, 1, 28, 24, 46, 27, 40, 1, 30, 1, 1,
        35, 10, 2, 1, 35, 9, 37, 38, 1, 47, 42, 10, 0, 45, 45, 24, 1
    };
    private static final int[] GET_MASK = {0, 1, 3, 7, 15, 31, 63, 127, 255};

    private static final int[] REVERSAL = new int[256];
    private static final int[] LEFT = new int[256];
    private static final int[] RIGHT = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int right = 8;
            int left = 8;
            int v = i;
            int rev = 0;
            for (int bit = 0; bit < 8; bit++) {
                rev <<= 1;
                if ((v & 1) == 1) {
                    if (right > bit) {
                        right = bit;
                    }
                    rev |= 1;
                    left = 7 - bit;
                }
                v >>= 1;
            }
            REVERSAL[i] = rev;
            RIGHT[i] = right;
            LEFT[i] = left;
        }
    }

    private final Events events;
    private final Ilo3Crypto.Direction rx;

    private final int[] bitsToRead = BITS_TO_READ_INIT.clone();
    private final int[] next1 = NEXT_1_INIT.clone();

    // cache de couleurs
    private int ccActive;
    private final int[] ccColor = new int[17];
    private final int[] ccUsage = new int[17];
    private final int[] ccBlock = new int[17];
    private int pixcode = 38;

    private final int[] block = new int[256];
    private int[] clipped = new int[0];
    private int pixelCount;
    private int sizeX;
    private int sizeY;
    private int lastX;
    private int lastY;
    private int newX;
    private int newY;
    private int color;
    private int lastColor = 0xFF000000;
    private int red;
    private int green;
    private int blue;

    private int ibAcc;
    private int ibBcnt;
    private int zeroCount;
    private int state;
    private int nextState;
    private int code;
    private long countBytes;
    private long timeoutCount;
    private int fatalCount;

    private final int[] cmdBuff = new int[256];
    private int cmdCount;
    private int cmdLast;
    private int printChan;
    private final StringBuilder printString = new StringBuilder();

    private int bitsPerColor = 5;
    private int blockHeight = 16;
    private boolean halfHeightCapable;
    private boolean videoDetected = true;
    private int dispX;
    private int dispY;
    private boolean dispInitialized;

    private boolean encrypted;
    /** Capture de diagnostic des octets vidéo déchiffrés (tests) ; {@code null} en production. */
    private java.io.OutputStream tap;
    private int cipherMode;

    Ilo3VideoDecoder(Events events, Ilo3Crypto.Direction rx) {
        this.events = events;
        this.rx = rx;
        java.util.Arrays.fill(block, 0xFF000000);
        reset();
    }

    private void reset() {
        ccActive = 0;
        state = 0;
        nextState = 0;
        zeroCount = 0;
        ibAcc = 0;
        ibBcnt = 0;
        pixcode = 38;
        timeoutCount = 0;
    }

    void setTap(java.io.OutputStream tap) {
        this.tap = tap;
    }

    /** Mode de chiffrement actuellement actif pour le flux reçu (0 si aucun). */
    int activeCipher() {
        return encrypted ? cipherMode : Ilo3Crypto.NONE;
    }

    int screenWidth() {
        return dispX;
    }

    int screenHeight() {
        return dispY;
    }

    /** Alimente le décodeur avec des octets du réseau (déchiffrés ici dès que le chiffrement est actif). */
    void feed(byte[] buf, int off, int len) {
        for (int i = 0; i < len; i++) {
            int c = buf[off + i] & 0xFF;
            if (encrypted && rx != null) {
                c ^= rx.next(cipherMode);
            }
            if (tap != null) {
                try {
                    tap.write(c);
                } catch (java.io.IOException ignored) {
                    // capture de diagnostic : sans effet sur le décodage
                }
            }
            processByte(c);
        }
    }

    // --- cache de couleurs -------------------------------------------------------------------------------

    private void updatePixcode() {
        pixcode = ccActive < 2 ? 38 : (ccActive == 2 ? 4 : (ccActive == 3 ? 5 : (ccActive < 6 ? 6 : (ccActive < 10 ? 7 : 32))));
        next1[31] = pixcode;
    }

    private int cacheLru(int col) {
        int n2 = ccActive;
        int slot = 0;
        int found = 0;
        for (int i = 0; i < n2; i++) {
            if (col == ccColor[i]) {
                slot = i;
                found = 1;
                break;
            }
            if (ccUsage[i] == n2 - 1) {
                slot = i;
            }
        }
        int oldUsage = ccUsage[slot];
        if (found == 0) {
            if (n2 < 17) {
                slot = n2;
                oldUsage = n2++;
                ccActive = n2;
                updatePixcode();
            }
            ccColor[slot] = col;
        }
        ccBlock[slot] = 1;
        for (int i = 0; i < n2; i++) {
            if (ccUsage[i] < oldUsage) {
                ccUsage[i]++;
            }
        }
        ccUsage[slot] = 0;
        return found;
    }

    private int cacheFind(int c) {
        int n2 = ccActive;
        for (int i = 0; i < n2; i++) {
            if (c == ccUsage[i]) {
                int col = ccColor[i];
                for (int j = 0; j < n2; j++) {
                    if (ccUsage[j] < c) {
                        ccUsage[j]++;
                    }
                }
                ccUsage[i] = 0;
                ccBlock[i] = 1;
                return col;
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
        updatePixcode();
    }

    // --- sortie des blocs ---------------------------------------------------------------------------------

    private int toArgb(int packed) {
        int bits = bitsPerColor;
        int mask = (1 << bits) - 1;
        int shift = 8 - bits;
        int r = ((packed >> (bits * 2)) & mask) << shift;
        int g = ((packed >> bits) & mask) << shift;
        int b = (packed & mask) << shift;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private void nextBlock(int n) {
        pixelCount = 0;
        nextState = 1;
        int x = lastX * BLOCK_WIDTH;
        int y = lastY * blockHeight;
        while (n != 0) {
            if (videoDetected) {
                paste(x, y);
            }
            x += BLOCK_WIDTH;
            if (++lastX >= sizeX) {
                break;
            }
            --n;
        }
    }

    private void paste(int x, int y) {
        if (x < 0 || x >= dispX || y < 0) {
            return;
        }
        int rows = blockHeight == 8 ? 8 : (y + 16 > dispY ? dispY - y : 16);
        if (y + rows > dispY) {
            rows = dispY - y;
        }
        if (rows <= 0) {
            return;
        }
        int w = Math.min(BLOCK_WIDTH, dispX - x);
        if (w == BLOCK_WIDTH && rows * BLOCK_WIDTH == block.length) {
            events.onBlock(x, y, w, rows, block);
            return;
        }
        int length = w * rows;
        if (clipped.length != length) {
            clipped = new int[length];
        }
        if (w == BLOCK_WIDTH) {
            System.arraycopy(block, 0, clipped, 0, length);
        } else {
            for (int r = 0; r < rows; r++) {
                System.arraycopy(block, r * BLOCK_WIDTH, clipped, r * w, w);
            }
        }
        events.onBlock(x, y, w, rows, clipped);
    }

    private void setDimensions(int w, int h, boolean forceClear) {
        if (w != dispX || h != dispY || !dispInitialized || forceClear) {
            boolean changed = w != dispX || h != dispY || !dispInitialized;
            dispX = w;
            dispY = h;
            dispInitialized = true;
            if (changed) {
                events.onResize(w, h);
            } else {
                events.onClear();
            }
        }
    }

    private void clearScreen() {
        if (dispX != 0 || dispY != 0) {
            setDimensions(dispX, dispY, true);
        }
    }

    // --- lecture de bits -------------------------------------------------------------------------------------

    private void addBits(int c) {
        ibAcc |= c << ibBcnt;
        ibBcnt += 8;
        zeroCount += RIGHT[c];
        if (zeroCount > 30) {
            nextState = 43;
            state = 43;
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
            --ibBcnt;
            return;
        }
        if (n == 0) {
            return;
        }
        int v = ibAcc & GET_MASK[n];
        ibBcnt -= n;
        ibAcc >>= n;
        v = REVERSAL[v];
        code = v >> (8 - n);
    }

    private void setBitsPerColor(int n) {
        bitsPerColor = 5 - (n & 3);
        bitsToRead[8] = bitsPerColor;
        bitsToRead[9] = bitsPerColor;
        bitsToRead[41] = bitsPerColor;
        bitsToRead[42] = bitsPerColor;
    }

    private void setVideoDecryption(int n) {
        switch (n) {
            case 0:
                encrypted = false;
                cipherMode = 0;
                break;
            case 1:
            case 2:
            case 3:
                encrypted = true;
                cipherMode = n;
                break;
            default:
                encrypted = false;
                break;
        }
        events.onCipher(n);
    }

    private void setHalfHeight() {
        if (dispX > 1616 && halfHeightCapable) {
            if (blockHeight != 8) {
                blockHeight = 8;
                bitsToRead[21] = 8;
                bitsToRead[17] = 8;
                bitsToRead[39] = 8;
                bitsToRead[30] = 8;
            }
        } else if (dispX <= 1616 && blockHeight != 16) {
            // au-delà de 1616 sans demi-hauteur : la taille de bloc reste inchangée (comme l'applet)
            blockHeight = 16;
            bitsToRead[21] = 7;
            bitsToRead[17] = 7;
            bitsToRead[39] = 7;
            bitsToRead[30] = 7;
        }
    }

    // --- machine à états ----------------------------------------------------------------------------------

    private void processByte(int c) {
        int status = processBits(c);
        if (status != 0) {
            state = 38;
            nextState = 38;
            fatalCount = 0;
            events.onRefreshRequested();
        }
    }

    private int processBits(int c) {
        addBits(c);
        ++countBytes;
        int n = 0;
        while (n == 0) {
            int need = bitsToRead[state];
            if (need > ibBcnt) {
                break;
            }
            getBits(need);
            nextState = code == 0 ? NEXT_0[state] : next1[state];
            switch (state) {
                case 3:
                case 4:
                case 5:
                case 6:
                case 7:
                case 32:
                    if (ccActive == 1) {
                        code = ccUsage[0];
                    } else if (state == 4) {
                        code = 0;
                    } else if (state == 3) {
                        code = 1;
                    } else if (code != 0) {
                        ++code;
                    }
                    color = cacheFind(code);
                    if (color == -1) {
                        nextState = 38;
                        break;
                    }
                    lastColor = toArgb(color);
                    if (pixelCount >= blockHeight * BLOCK_WIDTH) {
                        nextState = 38;
                        break;
                    }
                    block[pixelCount++] = lastColor;
                    break;
                case 12:
                    if (code == 7) {
                        nextState = 14;
                        break;
                    }
                    if (code == 6) {
                        nextState = 13;
                        break;
                    }
                    code += 2;
                    repeatPixel();
                    break;
                case 13:
                    code += 8;
                    repeatPixel();
                    break;
                case 14:
                    repeatPixel();
                    break;
                case 33:
                    if (pixelCount >= blockHeight * BLOCK_WIDTH) {
                        nextState = 38;
                        break;
                    }
                    block[pixelCount++] = lastColor;
                    break;
                case 35:
                    nextState = pixcode;
                    break;
                case 9:
                    red = code << (bitsPerColor * 2);
                    break;
                case 41:
                    green = code << bitsPerColor;
                    break;
                case 8:
                    red = code << (bitsPerColor * 2);
                    green = code << bitsPerColor;
                    pixelBlue();
                    break;
                case 42:
                    pixelBlue();
                    break;
                case 17:
                case 26:
                    newX = code;
                    if (state == 17 && newX > sizeX) {
                        newX = 0;
                    }
                    break;
                case 39:
                    newY = code;
                    if (blockHeight == 16) {
                        newY &= 0x7F;
                    }
                    lastX = newX;
                    lastY = newY;
                    break;
                case 20:
                    code = lastX + code + 1;
                    setLastX();
                    break;
                case 21:
                    setLastX();
                    break;
                case 27:
                    if (timeoutCount == countBytes - 1) {
                        nextState = 38;
                    }
                    if ((ibBcnt & 7) != 0) {
                        getBits(ibBcnt & 7);
                    }
                    timeoutCount = countBytes;
                    break;
                case 24:
                    if (cmdCount != 0 && cmdCount - 1 < cmdBuff.length) {
                        cmdBuff[cmdCount - 1] = cmdLast;
                    }
                    if (cmdCount < cmdBuff.length + 1) {
                        ++cmdCount;
                    }
                    cmdLast = code;
                    break;
                case 46:
                    if (code != 0) {
                        break;
                    }
                    firmwareCommand();
                    cmdCount = 0;
                    break;
                case 44:
                    printChan = code;
                    printString.setLength(0);
                    break;
                case 45:
                    if (code != 0) {
                        if (printString.length() < MAX_PRINT) {
                            printString.append((char) code);
                        }
                        break;
                    }
                    events.onPrint(printChan, printString.toString());
                    nextState = 1;
                    break;
                case 0:
                    ccActive = 0;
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
                case 38:
                    if (fatalCount == 40 || fatalCount == 11680) {
                        events.onRefreshRequested();
                    }
                    if (++fatalCount == 120000) {
                        events.onRefreshRequested();
                    }
                    if (fatalCount == 12000000) {
                        events.onRefreshRequested();
                        fatalCount = 41;
                    }
                    break;
                case 34:
                    nextBlock(1);
                    break;
                case 29:
                    code += 2;
                    nextBlock(code);
                    break;
                case 30:
                    nextBlock(code);
                    break;
                case 40:
                    sizeX = newX;
                    sizeY = code;
                    break;
                case 47:
                    modeSet();
                    break;
                case 43:
                    if (nextState == state) {
                        break;
                    }
                    ibBcnt = 0;
                    ibAcc = 0;
                    zeroCount = 0;
                    countBytes = 0;
                    break;
                case 37:
                    events.onExit();
                    return 1;
                default:
                    break;
            }
            if (nextState == 2 && pixelCount == blockHeight * BLOCK_WIDTH) {
                nextBlock(1);
                cachePrune();
            }
            if (state == nextState && state != 45 && state != 38 && state != 43) {
                n = 6;
                continue;
            }
            state = nextState;
        }
        return n;
    }

    private void setLastX() {
        lastX = code;
        if (blockHeight == 16) {
            lastX &= 0x7F;
        }
    }

    private void pixelBlue() {
        blue = code;
        color = red | green | blue;
        int hit = cacheLru(color);
        if (hit != 0) {
            nextState = 38;
            return;
        }
        lastColor = toArgb(color);
        if (pixelCount >= blockHeight * BLOCK_WIDTH) {
            nextState = 38;
            return;
        }
        block[pixelCount++] = lastColor;
    }

    private void repeatPixel() {
        for (int i = 0; i < code; i++) {
            if (pixelCount >= blockHeight * BLOCK_WIDTH) {
                nextState = 38;
                return;
            }
            block[pixelCount++] = lastColor;
        }
    }

    private void modeSet() {
        lastX = 0;
        lastY = 0;
        pixelCount = 0;
        ccActive = 0;
        int w = sizeX * BLOCK_WIDTH;
        int h = sizeY * 16 + code;
        videoDetected = w != 0 && h != 0;
        if (!videoDetected) {
            clearScreen();
            events.onNoVideo();
            return;
        }
        setDimensions(w, h, false);
        setHalfHeight();
    }

    private void firmwareCommand() {
        switch (cmdLast) {
            case 1:
                nextState = 37;
                break;
            case 2:
                nextState = 44;
                break;
            case 3:
                events.onFrameRate(cmdBuff[0]);
                break;
            case 4:
                events.onPower(true);
                break;
            case 5:
                events.onPower(false);
                clearScreen();
                newX = 50;
                code = 38;
                break;
            case 6:
                clearScreen();
                break;
            case 9:
                if ((ibBcnt & 7) != 0) {
                    getBits(ibBcnt & 7);
                }
                break;
            case 10:
                events.onSeize();
                break;
            case 11:
                setBitsPerColor(cmdBuff[0]);
                break;
            case 12:
                setVideoDecryption(cmdBuff[0]);
                break;
            case 13:
                setBitsPerColor(cmdBuff[0]);
                setVideoDecryption(cmdBuff[1]);
                halfHeightCapable = (cmdBuff[3] & 8) != 0;
                events.onHeader(bitsPerColor, cmdBuff[1], cmdBuff[2], cmdBuff[3]);
                break;
            case 16:
                events.onAckRequested();
                break;
            default:
                break;
        }
    }
}
