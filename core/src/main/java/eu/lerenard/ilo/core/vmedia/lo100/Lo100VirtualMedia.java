package eu.lerenard.ilo.core.vmedia.lo100;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.IloSessionContext;
import eu.lerenard.ilo.core.kvm.lo100.Lo100Link;
import eu.lerenard.ilo.core.kvm.lo100.Lo100Reader;
import eu.lerenard.ilo.core.kvm.lo100.Lo100Wire;
import eu.lerenard.ilo.core.vmedia.ImageSource;
import eu.lerenard.ilo.core.vmedia.VirtualCd;
import eu.lerenard.ilo.core.web.Lo100Web;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.IOException;
import java.net.BindException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * CD-ROM virtuel du LO100 à partir d'une image locale (ISO, lecture seule), monté comme le fait l'applet
 * {@code MahoganyViewer} :
 *
 * <ol>
 *   <li>une session Mahogany dédiée au média (même connexion que la console, {@link Lo100Link}) ;
 *   <li>une écoute TCP locale (port 5901 de l'applet si libre) ;
 *   <li>{@code StorageClientConnect} (153) annonce au BMC l'adresse, le port et le type du partage ;
 *   <li>le BMC se connecte à cette écoute et lit l'image par commandes SCSI ({@link Lo100StorageServer}) ;
 *   <li>{@code StorageStatus} (137) confirme (état « connecté ») ou refuse le montage.
 * </ol>
 *
 * <p>{@link #close()} envoie {@code StorageClientDisconnect} (154), attend l'état « déconnecté », puis ferme la
 * session, l'écoute et l'image (cette classe en prend la propriété). Voir {@code docs/protocol-lo100-media.md}.
 * La surface publique ({@link #isOpen()}, {@link #bytesRead()}, {@link #close()}, {@link VirtualCd.Listener}) est
 * celle de {@link VirtualCd}. Les rappels du {@code Listener} viennent des threads du média.
 */
public final class Lo100VirtualMedia implements VirtualCd {
    /** Port d'écoute de l'applet ({@code DEFAULT_DEVICE_STORAGE_PORT}). */
    public static final int DEFAULT_PORT = 5901;
    /** Au-delà, l'image est annoncée comme DVD. */
    private static final long CD_MAX_BYTES = 737_280_000L;
    private static final int HANDSHAKE_TIMEOUT_S = 20;
    private static final int CONTROL_TIMEOUT_S = 8;
    private static final int OTHER_SESSION_POLLS = 20;
    private static final int OTHER_SESSION_POLL_MS = 250;
    private static final int MOUNT_TIMEOUT_S = 20;
    private static final int UNMOUNT_TIMEOUT_S = 4;
    private static final String DEFAULT_NAME = "image.iso";

    private final Lo100Link link;
    private final ImageSource image;
    private final VirtualCd.Listener listener;
    private final String name;
    private final CountDownLatch handshake = new CountDownLatch(1);
    private final CountDownLatch storageReady = new CountDownLatch(1);
    private final CountDownLatch mounted = new CountDownLatch(1);
    private final CountDownLatch unmounted = new CountDownLatch(1);

    private volatile Lo100StorageServer server;
    private volatile Lo100Reader.MultiUser multiUser;
    private volatile boolean requested;
    private volatile boolean connected;
    private volatile boolean closing;
    private volatile boolean open = true;
    private volatile boolean bmcConnected;
    private volatile String failure;
    private boolean closeNotified;

    private Lo100VirtualMedia(Lo100Link link, ImageSource image, VirtualCd.Listener listener, String name) {
        this.link = link;
        this.image = image;
        this.listener = listener;
        this.name = name;
    }

    /** Monte {@code img} comme CD-ROM ; équivalent de {@code mount(ctx, img, "image.iso", 5901, l, null)}. */
    public static Lo100VirtualMedia mount(IloSessionContext ctx, ImageSource img, VirtualCd.Listener l)
            throws IOException {
        return mount(ctx, img, DEFAULT_NAME, DEFAULT_PORT, l, null);
    }

    /**
     * Monte {@code img} comme CD-ROM virtuel ; bloque jusqu'à l'état « connecté » du BMC. En cas d'échec l'image
     * est fermée et une {@link IOException} est levée.
     *
     * @param name nom annoncé au BMC (affiché par l'applet comme chemin du partage)
     * @param listenPort port d'écoute préféré (0 : choisi par le système) ; un port occupé est remplacé
     * @param trace reçoit une ligne par message du protocole de stockage (débogage), ou null
     */
    public static Lo100VirtualMedia mount(IloSessionContext ctx, ImageSource img, String name, int listenPort,
            VirtualCd.Listener l, Consumer<String> trace) throws IOException {
        Lo100VirtualMedia m = null;
        Lo100Link link = null;
        ServerSocket ss = null;
        try {
            WebSession web = ctx.newWebSession();
            try {
                if (!(web instanceof Lo100Web)) {
                    throw new IloException("Session web LO100 attendue");
                }
                link = Lo100Link.connect(ctx, (Lo100Web) web);
            } finally {
                web.close();
            }
            InetAddress local = link.localAddress();
            if (!(local instanceof Inet4Address)) {
                throw new IOException(Messages.t("media.lo100.ipv4"));
            }
            ss = listen(local, listenPort);
            m = new Lo100VirtualMedia(link, img, l, name == null || name.isEmpty() ? DEFAULT_NAME : name);
            m.server = new Lo100StorageServer(ss, link.peerAddress(), img, m.new Events(), trace);
            m.server.start();
            m.start(local.getAddress(), ss.getLocalPort());
            return m;
        } catch (IOException | RuntimeException e) {
            if (m != null) {
                m.abort();
            } else {
                if (ss != null) {
                    try {
                        ss.close();
                    } catch (IOException ignored) {
                        // la cause d'origine prime
                    }
                }
                if (link != null) {
                    link.close();
                }
                try {
                    img.close();
                } catch (IOException ignored) {
                    // la cause d'origine prime
                }
            }
            throw e;
        }
    }

    private void start(byte[] ip, int port) throws IOException {
        Thread t = new Thread(this::readLoop, "lo100-media");
        t.setDaemon(true);
        t.start();
        try {
            if (!handshake.await(HANDSHAKE_TIMEOUT_S, TimeUnit.SECONDS)) {
                throw new IOException(Messages.t("media.lo100.no_handshake"));
            }
            Lo100Reader.MultiUser m = multiUser;
            if (m == null) {
                throw new IOException(failure != null ? failure : Messages.t("media.lo100.closed_handshake"));
            }
            if (m.status() == Lo100Reader.MultiUser.EPHEMERAL
                    || m.status() == Lo100Reader.MultiUser.FORCIBLE_DISCONNECT) {
                throw new IOException(Messages.t("media.lo100.refused"));
            }
            if (!m.canDoStorage() && m.status() == Lo100Reader.MultiUser.VIEW_ONLY && m.canTakeFullControl()) {
                // le BMC n'active le stockage que pour la session qui a le contrôle total (comme pour la console)
                // une session qui se ferme (la nôtre, juste avant) peut encore apparaître quelques instants
                for (int i = 0; i < OTHER_SESSION_POLLS && m.otherHasControl(); i++) {
                    Thread.sleep(OTHER_SESSION_POLL_MS);
                    m = multiUser;
                }
                if (m.otherHasControl()) {
                    String u = m.otherUser();
                    throw new IOException(Messages.t("media.lo100.other_session", u == null || u.isEmpty() ? "" : " (" + u + ")"));
                }
                // même séquence que la console : le BMC ne répond à la demande de contrôle qu'avec les deux suivantes
                link.send(Lo100Wire.requestPrimaryControl());
                link.send(Lo100Wire.requestKeyIndicators());
                link.send(Lo100Wire.requestVesaMode());
                storageReady.await(CONTROL_TIMEOUT_S, TimeUnit.SECONDS);
                m = multiUser;
            }
            if (!m.canDoStorage()) {
                throw new IOException(Messages.t("media.lo100.not_allowed"));
            }
            int type = image.length() > CD_MAX_BYTES
                    ? Lo100StorageProtocol.TYPE_DVD_ISO_IMAGE : Lo100StorageProtocol.TYPE_CD_ISO_IMAGE;
            requested = true;
            link.send(Lo100StorageProtocol.clientConnect(ip, port, type, name));
            if (!mounted.await(MOUNT_TIMEOUT_S, TimeUnit.SECONDS)) {
                throw new IOException(bmcConnected
                        ? Messages.t("media.lo100.not_confirmed")
                        : Messages.t("media.lo100.no_connect", String.valueOf(port)));
            }
            if (failure != null) {
                throw new IOException(failure);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Montage interrompu");
        }
        listener.onConnected();
    }

    private void readLoop() {
        String reason = null;
        try {
            Lo100Reader reader = new Lo100Reader(link, null, new Reader(), () -> open);
            while (open && reader.readMessage()) {
                // un message par tour
            }
            if (open && !closing) {
                reason = Messages.t("media.lo100.mahogany_closed");
            }
        } catch (IOException | RuntimeException e) {
            if (open) {
                reason = "Session Mahogany interrompue : " + e.getMessage();
            }
        }
        if (failure == null && reason != null && !connected) {
            failure = reason;
        }
        handshake.countDown();
        storageReady.countDown();
        mounted.countDown();
        unmounted.countDown();
        finish(reason);
    }

    /** Messages Mahogany du BMC. */
    private final class Reader implements Lo100Reader.Handler {
        @Override
        public void onMultiUserState(Lo100Reader.MultiUser state) {
            multiUser = state;
            handshake.countDown();
            if (state.canDoStorage()) {
                storageReady.countDown();
            }
        }

        @Override
        public void onServerDisconnect(int reason, String message) {
            failure = Messages.t("media.lo100.closed_msg", message);
        }

        @Override
        public void onStorageStatus(Lo100Reader.StorageStatus s) {
            if (!requested || s.shareIndex0 != 0) {
                return;
            }
            switch (s.status0) {
                case Lo100Reader.StorageStatus.STATUS_CONNECTED:
                    connected = true;
                    mounted.countDown();
                    break;
                case Lo100Reader.StorageStatus.STATUS_CONNECT_FAILED:
                    if (!connected) {
                        failure = Messages.t("media.lo100.connect_failed", String.valueOf(s.port));
                        mounted.countDown();
                    } else {
                        stopped(Messages.t("media.lo100.connection_lost"));
                    }
                    break;
                case Lo100Reader.StorageStatus.STATUS_DISCONNECT_ERROR:
                    if (!connected) {
                        failure = Messages.t("media.lo100.disconnect_error");
                        mounted.countDown();
                    } else {
                        stopped(Messages.t("media.lo100.disconnect_failed"));
                    }
                    break;
                case Lo100Reader.StorageStatus.STATUS_DISCONNECTED_BY_REQUEST:
                case Lo100Reader.StorageStatus.STATUS_NOT_CONNECTED:
                    if (connected) {
                        unmounted.countDown();
                        if (!closing) {
                            stopped(null);
                        }
                    }
                    break;
                default:
                    break;
            }
        }
    }

    /** Événements du serveur de stockage local. */
    private final class Events implements Lo100StorageServer.Listener {
        @Override
        public void onBmcConnected(String path) {
            bmcConnected = true;
        }

        @Override
        public void onProgress(long bytesRead) {
            listener.onProgress(bytesRead);
        }

        @Override
        public void onBmcDisconnected(String reasonOrNull) {
            // l'état du montage vient de StorageStatus ; une fermeture du BMC seule ne démonte rien
        }
    }

    private void stopped(String reason) {
        new Thread(() -> {
            close0(false);
            finish(reason);
        }, "lo100-media-stop").start();
    }

    private void finish(String reasonOrNull) {
        boolean notify;
        synchronized (this) {
            notify = !closeNotified;
            closeNotified = true;
        }
        open = false;
        closeResources();
        if (notify && connected) {
            listener.onClosed(reasonOrNull);
        }
    }

    private void closeResources() {
        if (server != null) {
            server.close();
        }
        link.close();
        try {
            image.close();
        } catch (IOException ignored) {
            // fermeture best effort
        }
    }

    private void abort() {
        open = false;
        closing = true;
        link.disconnect();
        closeResources();
    }

    @Override
    public boolean isOpen() {
        return open;
    }

    /** Octets de l'image lus par le BMC jusqu'ici. */
    @Override
    public long bytesRead() {
        return server == null ? 0 : server.bytesRead();
    }

    /** Commandes SCSI traitées jusqu'ici. */
    public long commands() {
        return server == null ? 0 : server.commands();
    }

    /** Port d'écoute local annoncé au BMC. */
    public int listenPort() {
        return server == null ? 0 : server.port();
    }

    /** Démonte le média ({@code StorageClientDisconnect}), ferme la session, l'écoute et l'image. Idempotent. */
    @Override
    public void close() {
        close0(true);
        finish(null);
    }

    private synchronized void close0(boolean wait) {
        if (closing) {
            return;
        }
        closing = true;
        if (connected && link.isOpen()) {
            try {
                link.send(Lo100StorageProtocol.clientDisconnect());
                if (wait) {
                    unmounted.await(UNMOUNT_TIMEOUT_S, TimeUnit.SECONDS);
                }
            } catch (IOException ignored) {
                // le BMC a pu fermer avant nous
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        open = false;
        link.disconnect();
    }

    private static ServerSocket listen(InetAddress local, int preferred) throws IOException {
        ServerSocket ss = new ServerSocket();
        try {
            ss.setReuseAddress(true);
            try {
                ss.bind(new InetSocketAddress(local, preferred));
            } catch (BindException e) {
                if (preferred == 0) {
                    throw e;
                }
                ss.bind(new InetSocketAddress(local, 0));
            }
            return ss;
        } catch (IOException | RuntimeException e) {
            try {
                ss.close();
            } catch (IOException closeError) {
                e.addSuppressed(closeError);
            }
            throw e;
        }
    }
}
