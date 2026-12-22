package eu.lerenard.ilo.core.kvm.ilo3;

import java.io.ByteArrayOutputStream;

/**
 * Générateur de flux DVC pseudo-aléatoires reproductibles. Il existe aussi en Go
 * ({@code /tmp/ilo3-go/ref/harness.go}, programme de référence qui a produit
 * {@code ilo3/dvc-vectors.txt}) : les deux doivent rester strictement identiques, y compris
 * l'ordre de consommation du générateur.
 *
 * <p>Un flux alterne des « épisodes » : resynchronisation (au moins 32 bits à zéro), en-tête firmware
 * facultatif, changement de mode, puis blocs de pixels, commandes de déplacement, de répétition de blocs,
 * commandes firmware diverses et bits aléatoires.
 */
final class DvcStreamGenerator {
    private DvcStreamGenerator() {
    }

    /** xorshift64* : les mêmes constantes que côté Go. */
    private static final class Rng {
        private long s;

        Rng(int i) {
            long v = (i + 1L) * 0x9E3779B97F4A7C15L;
            s = v == 0 ? 1 : v;
            next();
            next();
            next();
        }

        long next() {
            s ^= s >>> 12;
            s ^= s << 25;
            s ^= s >>> 27;
            return s * 2685821657736338717L;
        }

        int intn(int n) {
            return (int) Long.remainderUnsigned(next() >>> 33, n);
        }
    }

    private static final class Bits {
        final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int cur;
        int nbit;

        void bit(int b) {
            if (b != 0) {
                cur |= 1 << nbit;
            }
            nbit++;
            if (nbit == 8) {
                buf.write(cur);
                cur = 0;
                nbit = 0;
            }
        }

        void put(int v, int n) {
            for (int k = n - 1; k >= 0; k--) {
                bit((v >> k) & 1);
            }
        }

        void align() {
            while (nbit != 0) {
                bit(0);
            }
        }

        int bytes() {
            return buf.size();
        }
    }

    private static final int[] BPC_PICK = {0, 0, 0, 0, 1, 1, 2, 3};

    static byte[] stream(int index) {
        final Rng r = new Rng(index);
        final int target = 64 + r.intn(19937);
        final Bits w = new Bits();
        final int[] st = {5, 16, 0, 0}; // bpc, bh, capable, uniq
        for (; w.bytes() < target; ) {
            resync(w, r);
            if (r.intn(10) < 3) {
                int b = BPC_PICK[r.intn(8)];
                int[] params = {b, r.intn(2), r.intn(256), 8 * r.intn(2)};
                firmware(w, 13, params);
                st[0] = 5 - params[0];
                st[2] = (params[3] & 8) != 0 ? 1 : 0;
            }
            int sx = 1 + r.intn(6);
            if (r.intn(10) == 0) {
                sx = 1 + r.intn(127);
            }
            int sy = 1 + r.intn(6);
            int sy1 = r.intn(16);
            w.put(0b101100, 6);
            w.put(sx, 7);
            w.put(sy, 7);
            w.put(sy1, 4);
            if (sx * 16 > 1616 && st[2] != 0) {
                st[1] = 8;
            } else if (sx * 16 <= 1616) {
                st[1] = 16;
            }
            int nb = 1 + r.intn(6);
            for (int k = 0; k < nb; k++) {
                switch (r.intn(10)) {
                    case 0:
                    case 1:
                        moveCmd(w, r, st);
                        break;
                    case 2:
                        blockCmd(w, r, st);
                        break;
                    case 3:
                        misc(w, r, st);
                        break;
                    case 4: {
                        int n = 1 + r.intn(40);
                        for (int q = 0; q < n; q++) {
                            w.bit(r.intn(2));
                        }
                        break;
                    }
                    default:
                        pixelBlock(w, r, st);
                        break;
                }
            }
        }
        w.align();
        return w.buf.toByteArray();
    }

    private static void firmware(Bits w, int op, int[] params) {
        w.put(0b10111, 5);
        int total = params.length + 1;
        for (int k = 0; k < total; k++) {
            w.put(k < params.length ? params[k] : op, 8);
            w.bit(k + 1 < total ? 1 : 0);
        }
    }

    private static void resync(Bits w, Rng r) {
        w.align();
        int n = 4 + r.intn(3);
        for (int k = 0; k < n; k++) {
            w.put(0, 8);
        }
        w.put(1 + r.intn(255), 8);
    }

    private static int nextColor(int[] st) {
        st[3]++;
        return (st[3] * 40503 + 12345) & ((1 << (3 * st[0])) - 1);
    }

    private static void rgb(Bits w, int[] st) {
        int bpc = st[0];
        int c = nextColor(st);
        int m = (1 << bpc) - 1;
        w.put(0b001, 3);
        w.put((c >> (2 * bpc)) & m, bpc);
        w.put((c >> bpc) & m, bpc);
        w.put(c & m, bpc);
    }

    private static void pixelBlock(Bits w, Rng r, int[] st) {
        w.bit(0);
        int total = st[1] * 16;
        int count = 0;
        while (count < total) {
            int pick = r.intn(8);
            if (pick == 0) {
                w.put(0b000, 3);
                w.put(nextColor(st) & ((1 << st[0]) - 1), st[0]);
            } else if (pick == 1 && count >= 2) {
                w.bit(1);
                count++;
                w.bit(0);
                continue;
            } else {
                rgb(w, st);
            }
            count++;
            switch (r.intn(6)) {
                case 0:
                    if (count + 1 <= total) {
                        w.put(0b10, 2);
                        count++;
                        continue;
                    }
                    w.bit(0);
                    break;
                case 1: {
                    int c = r.intn(6);
                    if (count + c + 2 <= total) {
                        w.put(0b11, 2);
                        w.put(c, 3);
                        count += c + 2;
                        continue;
                    }
                    w.bit(0);
                    break;
                }
                default:
                    w.bit(0);
                    break;
            }
        }
    }

    private static int moveWidth(int[] st) {
        return st[1] == 8 ? 8 : 7;
    }

    private static void moveCmd(Bits w, Rng r, int[] st) {
        switch (r.intn(3)) {
            case 0: {
                int wd = moveWidth(st);
                w.put(0b11, 2);
                w.put(r.intn(1 << wd), wd);
                w.put(r.intn(1 << wd), wd);
                break;
            }
            case 1:
                w.put(0b1000, 4);
                w.put(r.intn(8), 3);
                break;
            default: {
                int wd = moveWidth(st);
                w.put(0b1001, 4);
                w.put(r.intn(1 << wd), wd);
                break;
            }
        }
    }

    private static void blockCmd(Bits w, Rng r, int[] st) {
        switch (r.intn(3)) {
            case 0:
                w.put(0b10100, 5);
                break;
            case 1:
                w.put(0b1010100, 7);
                w.put(r.intn(8), 3);
                break;
            default: {
                int wd = moveWidth(st);
                w.put(0b1010101, 7);
                w.put(r.intn(1 << wd), wd);
                break;
            }
        }
    }

    private static void misc(Bits w, Rng r, int[] st) {
        int[] ops = {2, 3, 4, 5, 6, 9, 10, 11, 12, 16, 128, 7, 8};
        int op = ops[r.intn(ops.length)];
        int[] params;
        switch (op) {
            case 11:
                params = new int[] {BPC_PICK[r.intn(8)]};
                st[0] = 5 - params[0];
                break;
            case 12:
                params = new int[] {r.intn(4)};
                break;
            case 3:
                params = new int[] {r.intn(60)};
                break;
            default: {
                int n = r.intn(3);
                params = new int[n];
                for (int k = 0; k < n; k++) {
                    params[k] = r.intn(256);
                }
                break;
            }
        }
        firmware(w, op, params);
        if (op == 2) {
            w.put(1 + r.intn(4), 8);
            int n = r.intn(6);
            for (int k = 0; k < n; k++) {
                w.put(32 + r.intn(90), 8);
            }
            w.put(0, 8);
        }
    }
}
