package eu.lerenard.ilo.core.kvm.lo100;

import eu.lerenard.ilo.core.IloSessionContext;
import eu.lerenard.ilo.core.web.Lo100Web;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;

/**
 * Connexion TCP Mahogany vers le BMC du LO100 (port {@code NonSecure_KVMPort}, 80 par défaut) : un seul canal
 * pour la vidéo, le clavier, la souris, la gestion de session et les commandes de stockage. Réutilisable par la
 * console ({@link Lo100Console}) et par le média virtuel : {@link #connect} établit la socket et émet le
 * {@code ClientNOP} initial ; la lecture est confiée à un {@link Lo100Reader} qui répond lui-même au
 * {@code ServerHandshake} par le {@code ClientHandshake} ; les messages sortants viennent de {@link Lo100Wire}.
 */
public final class Lo100Link implements Closeable {
    public static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 1000;

    private final Socket socket;
    private final OutputStream out;
    private final String userName;
    private final String token;
    private final Object writeLock = new Object();
    private volatile boolean open = true;

    private Lo100Link(Socket socket, String userName, String token) throws IOException {
        this.socket = socket;
        this.out = socket.getOutputStream();
        this.userName = userName;
        this.token = token;
    }

    /**
     * Lit {@code /kvms.html} avec la session Digest {@code web} (nouveau jeton {@code httpdata} à chaque lecture),
     * ouvre la socket et émet le {@code ClientNOP}. Le type de session de la page doit être {@code kvm} (TCP clair).
     */
    public static Lo100Link connect(IloSessionContext ctx, Lo100Web web) throws IOException {
        Lo100Web.KvmParams p = web.kvmParams();
        if (!"kvm".equalsIgnoreCase(p.sessionType)) {
            throw new IOException("Type de session LO100 non pris en charge : " + p.sessionType
                    + " (seul « kvm », TCP en clair, l'est)");
        }
        Socket s = ctx.openTcp(p.kvmPort, CONNECT_TIMEOUT_MS);
        try {
            s.setTcpNoDelay(true);
            s.setSoTimeout(READ_TIMEOUT_MS);
            Lo100Link l = new Lo100Link(s, p.userName, p.httpData);
            l.send(Lo100Wire.nop());
            return l;
        } catch (IOException | RuntimeException e) {
            try {
                s.close();
            } catch (IOException ignored) {
                // la cause d'origine prime
            }
            throw e;
        }
    }

    /** Nom d'utilisateur de la console (paramètre {@code username} de l'applet). */
    public String userName() {
        return userName;
    }

    public InetAddress localAddress() {
        return socket.getLocalAddress();
    }

    public InetAddress peerAddress() {
        return socket.getInetAddress();
    }

    /** Message de poignée de main à émettre en réponse au {@code ServerHandshake}. */
    byte[] handshake() {
        return Lo100Wire.clientHandshake(userName, token);
    }

    public InputStream in() throws IOException {
        return socket.getInputStream();
    }

    /** Émet un message de {@link Lo100Wire} (thread-safe). */
    public void send(byte[] message) throws IOException {
        synchronized (writeLock) {
            out.write(message);
            out.flush();
        }
    }

    public boolean isOpen() {
        return open && !socket.isClosed();
    }

    /** Ferme la socket sans message d'adieu (voir {@link #disconnect}). Idempotent. */
    @Override
    public void close() {
        open = false;
        try {
            socket.close();
        } catch (IOException ignored) {
            // fermeture best effort
        }
    }

    /** Envoie {@code ClientDisconnect} (« Exit with success ») puis ferme. */
    public void disconnect() {
        if (isOpen()) {
            try {
                send(Lo100Wire.clientDisconnect(Lo100Wire.DISCONNECT_SUCCESS, "Exit with success"));
            } catch (IOException ignored) {
                // le BMC a pu fermer avant nous
            }
        }
        close();
    }
}
