package eu.lerenard.ilo.core.kvm.ilo3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/**
 * Test différentiel hors ligne du décodeur DVC de l'iLO 3 contre le décodeur Go de Firstlight (Apache-2.0).
 *
 * <p>{@code ilo3/dvc-vectors.txt} contient, pour 500 flux pseudo-aléatoires reproductibles
 * ({@link DvcStreamGenerator}, graine fixe = numéro du flux), l'empreinte du flux et celle du journal
 * d'événements produit par le décodeur Go de référence (blocs, redimensionnements, effacements, changements
 * de chiffrement, textes firmware). Le décodeur Java doit produire exactement le même journal.
 */
public class Ilo3VideoDecoderTest {
    private static String sha8(byte[] data) throws Exception {
        return DvcEventLog.hex(MessageDigest.getInstance("SHA-256").digest(data), 8);
    }

    private static List<String[]> vectors() throws IOException {
        List<String[]> out = new ArrayList<>();
        try (InputStream in = Ilo3VideoDecoderTest.class.getResourceAsStream("/ilo3/dvc-vectors.txt")) {
            assertNotNull("ressource ilo3/dvc-vectors.txt absente", in);
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                out.add(line.split(" "));
            }
        }
        return out;
    }

    private static DvcEventLog decode(byte[] stream, int chunk) {
        DvcEventLog log = new DvcEventLog();
        Ilo3VideoDecoder d = new Ilo3VideoDecoder(log, null);
        int off = 0;
        while (off < stream.length) {
            int n = Math.min(chunk, stream.length - off);
            d.feed(stream, off, n);
            off += n;
        }
        return log;
    }

    @Test
    public void matchesGoReferenceOnFiveHundredStreams() throws Exception {
        List<String[]> v = vectors();
        assertEquals(500, v.size());
        int withBlocks = 0;
        for (String[] e : v) {
            int index = Integer.parseInt(e[0]);
            byte[] stream = DvcStreamGenerator.stream(index);
            assertEquals("longueur du flux " + index, Integer.parseInt(e[1]), stream.length);
            assertEquals("empreinte du flux " + index, e[2], sha8(stream));
            DvcEventLog log = decode(stream, stream.length);
            assertEquals("nombre d'événements du flux " + index, Integer.parseInt(e[3]), log.lines.size());
            assertEquals("journal du flux " + index, e[4], log.digest());
            for (String l : log.lines) {
                if (l.startsWith("B ")) {
                    withBlocks++;
                    break;
                }
            }
        }
        assertTrue("les flux doivent produire des blocs, obtenu " + withBlocks, withBlocks > 250);
    }

    @Test
    public void resultDoesNotDependOnReadBoundaries() throws Exception {
        for (int index : new int[] {3, 11, 42, 99, 250}) {
            byte[] stream = DvcStreamGenerator.stream(index);
            String whole = decode(stream, stream.length).digest();
            assertEquals("découpage par 1 octet, flux " + index, whole, decode(stream, 1).digest());
            assertEquals("découpage par 7 octets, flux " + index, whole, decode(stream, 7).digest());
        }
    }
}
