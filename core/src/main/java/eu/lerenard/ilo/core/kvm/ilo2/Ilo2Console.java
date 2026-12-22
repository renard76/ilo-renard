package eu.lerenard.ilo.core.kvm.ilo2;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.IloSessionContext;
import eu.lerenard.ilo.core.kvm.ConsoleBusyException;
import eu.lerenard.ilo.core.kvm.ConsoleFactory;
import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameSink;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.tls.CertificatePin;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.IOException;
import java.net.ConnectException;
import java.net.Socket;
import java.net.SocketTimeoutException;

/**
 * Console distante iLO 2 sans Java. Séquence (voir {@code docs/protocol-ilo2.md}) : connexion web,
 * {@code GET /drc2fram.htm?restart=1} (arme l'écoute du port 23 pour quelques secondes), lecture des
 * paramètres {@code INFO*}, TCP vers {@code INFO6}, chaîne de connexion chiffrée RC4, attente du
 * déclencheur {@code ESC [ R}, puis flux vidéo DVC. La session web reste ouverte jusqu'à
 * {@link ConsoleSession#close()}, qui la ferme (logout).
 */
public final class Ilo2Console implements ConsoleFactory {
    /** Une tentative + 3 réessais de toute la séquence (la fenêtre d'écoute du port 23 est brève). */
    static final int MAX_ATTEMPTS = 4;

    private static final String CONSOLE_PAGE = "/drc2fram.htm?restart=1";
    private static final String SEIZE_PAGE = "/seizepg.htm";
    private static final int SEIZE_POLLS = 25;
    private static final long SEIZE_POLL_MS = 3_000;
    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int TRIGGER_TIMEOUT_MS = 20_000;
    private static final long RETRY_PAUSE_MS = 1_500;

    public Ilo2Console() {
    }

    @Override
    public ConsoleSession open(IloSessionContext ctx, FrameSink sink, ConsoleMode mode) throws IOException {
        return open(ctx, sink, mode, null);
    }

    /** Observateur des octets DVC déjà déchiffrés (diagnostic, captures de test). */
    public interface DvcTap {
        void onDvcBytes(byte[] buf, int off, int len);
    }

    /** Comme {@link #open(IloSessionContext, FrameSink, ConsoleMode)} avec un observateur du flux DVC (ou null). */
    public ConsoleSession open(IloSessionContext ctx, FrameSink sink, ConsoleMode mode, DvcTap tap)
            throws IOException {
        IOException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            WebSession web = null;
            Ilo2ConsoleSession session = null;
            try {
                web = ctx.newWebSession();
                Ilo2ConsoleParams params = fetchParams(web, mode);
                Socket socket = ctx.openTcp(params.port, CONNECT_TIMEOUT_MS);
                try {
                    session = new Ilo2ConsoleSession(web, socket, params, sink, tap);
                } catch (IOException | RuntimeException e) {
                    socket.close();
                    throw e;
                }
                session.handshake(TRIGGER_TIMEOUT_MS);
                session.start();
                return session;
            } catch (ConnectException | SocketTimeoutException e) {
                last = e; // fenêtre d'écoute passée : recommencer toute la séquence
            } catch (IOException e) {
                if (e instanceof ConsoleBusyException || e instanceof IloException || isPinFailure(e)) {
                    if (web != null) {
                        web.close();
                    }
                    throw e;
                }
                last = e; // coupure TLS/réseau passagère de l'iLO : on recommence
            } catch (RuntimeException e) {
                if (web != null) {
                    web.close();
                }
                throw e;
            }
            if (session != null) {
                session.abort();
            }
            if (web != null) {
                web.close();
            }
            if (attempt < MAX_ATTEMPTS) {
                try {
                    Thread.sleep(RETRY_PAUSE_MS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Ouverture de la console interrompue", ie);
                }
            }
        }
        throw new IOException(Messages.t("kvm.ilo2.unreachable", String.valueOf(MAX_ATTEMPTS), last == null ? "?" : last.getMessage()), last);
    }

    private static boolean isPinFailure(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof CertificatePin.CertificateMismatchException) {
                return true;
            }
        }
        return false;
    }

    private static Ilo2ConsoleParams fetchParams(WebSession web, ConsoleMode mode) throws IOException {
        Ilo2ConsoleParams params = readParams(web);
        if (!params.inUse) {
            return params;
        }
        // L'iLO 2 n'offre pas le partage : seule la prise de contrôle est possible.
        if (mode != ConsoleMode.SEIZE) {
            throw new ConsoleBusyException(Messages.t("kvm.ilo2.busy"), false);
        }
        if (!params.seizeAllowed) {
            throw new ConsoleBusyException(
                    Messages.t("kvm.ilo2.seize_disabled"), false);
        }
        return seize(web, params);
    }

    private static Ilo2ConsoleParams readParams(WebSession web) throws IOException {
        HttpWire.Response r = web.get(CONSOLE_PAGE);
        if (r.status != 200) {
            throw new IloException("HTTP " + r.status + " sur " + CONSOLE_PAGE);
        }
        return Ilo2ConsoleParams.parse(r.text());
    }

    /**
     * Bouton « Acquire » de la page d'occupation : attendre {@code rcseize_timeout} secondes puis charger
     * {@code /seizepg.htm} (« peut durer 30 secondes ou plus ») ; on relit ensuite la page console jusqu'à
     * ce que l'iLO la déclare libre.
     */
    private static Ilo2ConsoleParams seize(WebSession web, Ilo2ConsoleParams busy) throws IOException {
        pause(busy.seizeDelaySeconds * 1000L);
        HttpWire.Response r = web.get(SEIZE_PAGE);
        if (r.status >= 400) {
            throw new IloException("HTTP " + r.status + " sur " + SEIZE_PAGE);
        }
        for (int i = 0; i < SEIZE_POLLS; i++) {
            pause(SEIZE_POLL_MS);
            Ilo2ConsoleParams p = readParams(web);
            if (!p.inUse) {
                return p;
            }
        }
        throw new ConsoleBusyException(Messages.t("kvm.ilo2.still_busy"), false);
    }

    private static void pause(long ms) throws IOException {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Ouverture de la console interrompue", e);
        }
    }
}
