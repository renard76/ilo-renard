package eu.lerenard.ilo.core.ribcl;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

/**
 * Transport iLO 2 : XML brut sur la socket TLS (pas de HTTP). L'en-tête XML et le corps sont écrits
 * séparément, sans {@code \r\n} final (sinon l'iLO ajoute une réponse 0x0001 parasite). La réponse
 * est lue jusqu'à la fermeture de la socket.
 */
public final class RawRibclTransport implements RibclTransport {
    private static final int READ_TIMEOUT_MS = 20_000;

    private final HttpWire.Opener opener;

    public RawRibclTransport(HttpWire.Opener opener) {
        this.opener = opener;
    }

    @Override
    public String exchange(String ribclBody) throws IOException {
        try (Socket s = opener.open()) {
            s.setSoTimeout(READ_TIMEOUT_MS);
            OutputStream out = s.getOutputStream();
            out.write("<?xml version=\"1.0\"?>\r\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.write(ribclBody.getBytes(StandardCharsets.UTF_8));
            out.flush();
            InputStream in = s.getInputStream();
            ByteArrayOutputStream acc = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            try {
                int n;
                while ((n = in.read(buf)) >= 0) {
                    acc.write(buf, 0, n);
                }
            } catch (SocketTimeoutException e) {
                if (acc.size() == 0) {
                    throw e;
                }
            }
            return new String(acc.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
