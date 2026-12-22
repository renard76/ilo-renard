package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Réponses RIBCL réelles enregistrées en lecture seule sur les deux serveurs de test. */
public final class Fixtures {
    private Fixtures() {
    }

    /** Texte brut de {@code /fixtures/<ilo2|ilo3>/<name>.xml}. */
    public static String raw(String gen, String name) throws IOException {
        String path = "/fixtures/" + gen + "/" + name + ".xml";
        try (InputStream in = Fixtures.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IOException("Fixture introuvable : " + path);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    public static RibclResult load(String gen, String name) throws IOException {
        return RibclResult.parse(raw(gen, name));
    }

    public static boolean exists(String gen, String name) {
        return Fixtures.class.getResource("/fixtures/" + gen + "/" + name + ".xml") != null;
    }
}
