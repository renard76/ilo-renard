package eu.lerenard.ilo.core.ribcl;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.IloException;
import java.io.IOException;

/** Enveloppe des blocs dans {@code <RIBCL><LOGIN>} puis analyse la réponse. */
public final class RibclClient {
    private final RibclTransport transport;
    private final String user;
    private final String password;

    public RibclClient(RibclTransport transport, String user, String password) {
        this.transport = transport;
        this.user = user;
        this.password = password;
    }

    /** Document RIBCL complet pour un ou plusieurs blocs. Visible pour les tests. */
    public String envelope(String block) {
        return "<RIBCL VERSION=\"2.0\"><LOGIN USER_LOGIN=\"" + escape(user) + "\" PASSWORD=\""
                + escape(password) + "\">" + block + "</LOGIN></RIBCL>";
    }

    public RibclResult call(String block) throws IOException {
        String raw;
        try {
            raw = transport.exchange(envelope(block));
        } catch (IloException e) {
            throw e;
        } catch (IOException e) {
            throw new IloException(Messages.t("core.ribcl.exchange_failed", e.getMessage()), e);
        }
        return RibclResult.parse(raw);
    }

    public static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&':
                    b.append("&amp;");
                    break;
                case '<':
                    b.append("&lt;");
                    break;
                case '>':
                    b.append("&gt;");
                    break;
                case '"':
                    b.append("&quot;");
                    break;
                case '\'':
                    b.append("&apos;");
                    break;
                default:
                    b.append(c);
            }
        }
        return b.toString();
    }
}
