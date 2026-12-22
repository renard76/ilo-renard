package eu.lerenard.ilo.core.kvm.dvc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.kvm.FrameSink;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import org.junit.Test;

/**
 * Test différentiel hors connexion : le décodeur Java doit produire exactement les mêmes événements
 * que le module Python de ILO2Remastered ({@code core/src/test/python/dvc_reference.py}) sur 500 flux
 * pseudo-aléatoires reproductibles et 40 flux guidés. Les résumés attendus sont dans
 * {@code resources/dvc/} : le test ne nécessite pas Python.
 */
public class DvcDifferentialTest {
    private static final int STREAMS = 500;
    private static final long BASE_SEED = 0x494C4F32DC000000L;

    /** Même SplitMix64 que dvc_reference.py. */
    static final class SplitMix64 {
        private long state;

        SplitMix64(long seed) {
            this.state = seed;
        }

        long next() {
            state += 0x9E3779B97F4A7C15L;
            long z = state;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            return z ^ (z >>> 31);
        }

        /** Équivalent de {@code rng.next() % n} sur un entier 64 bits non signé. */
        long nextMod(long n) {
            return Long.remainderUnsigned(next(), n);
        }
    }

    /** Champ de n bits, bit de poids fort d'abord. */
    static void field(List<Integer> bits, long value, int n) {
        for (int b = n - 1; b >= 0; b--) {
            bits.add((int) ((value >> b) & 1));
        }
    }

    static byte[] bitsToBytes(List<Integer> bits) {
        List<Integer> b = new ArrayList<>(bits);
        while (b.size() % 8 != 0) {
            b.add(0);
        }
        byte[] out = new byte[b.size() / 8];
        for (int i = 0; i < b.size(); i += 8) {
            int v = 0;
            for (int k = 0; k < 8; k++) {
                v |= b.get(i + k) << k;
            }
            out[i / 8] = (byte) v;
        }
        return out;
    }

    static byte[] modeHeader(long w, long h, long c) {
        List<Integer> bits = new ArrayList<>(List.of(1, 0, 1, 1, 0, 0));
        field(bits, w, 7);
        field(bits, h, 7);
        field(bits, c, 4);
        byte[] tail = bitsToBytes(bits);
        byte[] out = new byte[6 + tail.length];
        out[5] = 1;
        System.arraycopy(tail, 0, out, 6, tail.length);
        return out;
    }

    static byte[] genStream(int index) {
        SplitMix64 rng = new SplitMix64(BASE_SEED + index);
        int length = (int) (64 + rng.nextMod(20000 - 64 + 1));
        int kind = index % 6;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (kind == 1) {
            out.write(new byte[5], 0, 5);
        }
        if (kind == 4 || kind == 5) {
            long w = 1 + rng.nextMod(20);
            long h = rng.nextMod(15);
            long c = rng.nextMod(16);
            byte[] hdr = modeHeader(w, h, c);
            out.write(hdr, 0, hdr.length);
        }
        long nextReset = 200 + rng.nextMod(800);
        while (out.size() < length) {
            long r = rng.next();
            if (kind == 3 && out.size() >= nextReset) {
                out.write(new byte[5], 0, 5);
                nextReset = out.size() + 200 + rng.nextMod(800);
            }
            if (kind == 2 || kind == 5) {
                int sel = (int) ((r >>> 8) & 7);
                out.write(sel == 0 ? 0x00 : sel == 1 ? 0xFF : (int) (r & 0xFF));
            } else {
                out.write((int) (r & 0xFF));
            }
        }
        byte[] all = out.toByteArray();
        byte[] res = new byte[length];
        System.arraycopy(all, 0, res, 0, length);
        return res;
    }

    /** Enregistre les événements au format de dvc_reference.py. */
    static final class Recorder implements FrameSink, DvcDecoder.Control {
        final StringBuilder log = new StringBuilder();
        int count;

        private void add(String line) {
            if (count++ > 0) {
                log.append('\n');
            }
            log.append(line);
        }

        @Override
        public void onConnected() {
        }

        @Override
        public void onResize(int width, int height) {
            add("R " + width + " " + height);
        }

        @Override
        public void onBlock(int x, int y, int w, int h, int[] argb) {
            assertEquals(16, w);
            assertEquals(16, h);
            assertEquals(256, argb.length);
            CRC32 crc = new CRC32();
            byte[] four = new byte[4];
            for (int v : argb) {
                assertEquals("alpha opaque", 0xFF, v >>> 24);
                four[0] = (byte) (v >>> 24);
                four[1] = (byte) (v >>> 16);
                four[2] = (byte) (v >>> 8);
                four[3] = (byte) v;
                crc.update(four);
            }
            add(String.format("B %d %d %08x", x, y, crc.getValue()));
        }

        @Override
        public void onStatus(String field, String text) {
            StringBuilder hex = new StringBuilder();
            for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
                hex.append(String.format("%02x", b));
            }
            add("S " + field + " " + hex);
        }

        @Override
        public void onSeized() {
            add("Z");
        }

        @Override
        public void onClosed(String reasonOrNull) {
        }

        @Override
        public void requestRefresh() {
            add("F");
        }

        @Override
        public void changeKey() {
            add("K");
        }

        String sha256() throws Exception {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(log.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder s = new StringBuilder();
            for (byte b : d) {
                s.append(String.format("%02x", b));
            }
            return s.toString();
        }
    }

    private static List<String[]> resourceLines(String name) throws IOException {
        List<String[]> lines = new ArrayList<>();
        try (InputStream in = DvcDifferentialTest.class.getResourceAsStream(name)) {
            assertTrue("ressource manquante : " + name, in != null);
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                if (!line.isEmpty()) {
                    lines.add(line.split(" "));
                }
            }
        }
        return lines;
    }

    private static byte[] fromHex(String hex) {
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }

    private static Recorder decode(byte[] data, long[] visits) {
        Recorder rec = new Recorder();
        DvcDecoder dec = new DvcDecoder(rec, rec);
        if (visits != null) {
            dec.trackStates();
        }
        dec.feed(data, 0, data.length);
        if (visits != null) {
            long[] v = dec.stateVisits();
            for (int i = 0; i < v.length; i++) {
                visits[i] += v[i];
            }
        }
        return rec;
    }

    private static void check(String[] ref, byte[] data, long[] visits) throws Exception {
        String id = ref[0];
        assertEquals("longueur du flux " + id, Integer.parseInt(ref[1]), data.length);
        Recorder rec = decode(data, visits);
        assertEquals("nombre d'événements, flux " + id, Integer.parseInt(ref[2]), rec.count);
        assertEquals("résumé des événements, flux " + id, ref[3], rec.sha256());
    }

    @Test
    public void randomStreamsMatchPythonReference() throws Exception {
        List<String[]> refs = resourceLines("/dvc/reference-vectors.txt");
        assertEquals(STREAMS, refs.size());
        long events = 0;
        for (int i = 0; i < STREAMS; i++) {
            String[] ref = refs.get(i);
            assertEquals(Integer.toString(i), ref[0]);
            check(ref, genStream(i), null);
            events += Long.parseLong(ref[2]);
        }
        assertTrue("les flux doivent émettre des événements", events > 100);
    }

    @Test
    public void guidedStreamsMatchPythonReference() throws Exception {
        List<String[]> refs = resourceLines("/dvc/smart-streams.txt");
        assertEquals(40, refs.size());
        long events = 0;
        for (String[] ref : refs) {
            check(ref, fromHex(ref[4]), null);
            events += Long.parseLong(ref[2]);
        }
        assertTrue("les flux guidés doivent émettre des blocs", events > 1000);
    }

    /**
     * Flux DVC déchiffré capturé sur un vrai iLO 2 (firmware 2.33, hôte allumé sans signal vidéo) :
     * l'iLO répète une remise à zéro, un mode 0×0 et une ligne d'état vide. Même résultat que le module Python.
     */
    @Test
    public void realIlo2CaptureMatchesPythonReference() throws Exception {
        List<String[]> refs = resourceLines("/dvc/real-ilo2-novideo.txt");
        assertEquals(1, refs.size());
        String[] ref = refs.get(0);
        check(ref, fromHex(ref[4]), null);
        Recorder rec = decode(fromHex(ref[4]), null);
        assertTrue(rec.log.toString(), rec.log.toString().contains("S text 4e6f20566964656f"));
        assertTrue("aucun bloc sans signal", !rec.log.toString().contains("B "));
    }

    /** Les flux de référence doivent exercer (presque) tous les états : sinon le test ne prouve rien. */
    @Test
    public void streamsExerciseTheStateMachine() throws Exception {
        long[] visits = new long[DvcDecoder.STATES];
        for (int i = 0; i < STREAMS; i++) {
            decode(genStream(i), visits);
        }
        for (String[] ref : resourceLines("/dvc/smart-streams.txt")) {
            decode(fromHex(ref[4]), visits);
        }
        StringBuilder missing = new StringBuilder();
        for (int s = 0; s < visits.length; s++) {
            if (visits[s] == 0) {
                missing.append(s).append(' ');
            }
        }
        assertEquals("états jamais visités : " + missing, "", missing.toString().trim());
    }
}
