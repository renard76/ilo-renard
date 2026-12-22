package eu.lerenard.ilo.core.vmedia.lo100;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.vmedia.ImageSource;
import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Remplace le « StorageServer » natif de l'applet du LO100 : après {@code StorageClientConnect}, le BMC se connecte
 * à ce serveur et lui adresse des commandes SCSI pour le CD-ROM virtuel ; le serveur répond en lisant l'image
 * (lecture seule, {@link Lo100CdTarget}). Le serveur ne fait qu'écouter : aucune connexion sortante.
 *
 * <p>Séquence d'une connexion (voir {@code docs/protocol-lo100-media.md}) : le BMC envoie un message
 * d'initialisation de 544 octets, le serveur répond 16 octets, puis chaque commande est un en-tête de 64 octets
 * suivi du CDB ; si elle porte des données sortantes celles-ci suivent en paquets de 64 octets d'en-tête et 4096
 * octets de données au plus ; le serveur répond par des paquets de données (au plus 4096 octets chacun) puis un
 * paquet d'état d'un octet (état SCSI).
 */
final class Lo100StorageServer implements Closeable {
    /** Notifications d'une connexion du BMC (appelées depuis les threads de connexion). */
    interface Listener {
        /** Le BMC a ouvert une connexion de stockage valide (après la réponse d'initialisation). */
        void onBmcConnected(String path);

        /** Octets de l'image lus par le BMC depuis le début. */
        void onProgress(long bytesRead);

        /** Une connexion s'est terminée ; {@code reasonOrNull} est null pour une fermeture propre. */
        void onBmcDisconnected(String reasonOrNull);
    }

    private static final int MAX_CONNECTIONS = 4;

    private final ServerSocket server;
    private final InetAddress peer;
    private final ImageSource image;
    private final Listener listener;
    private final Consumer<String> trace;
    private final AtomicLong bytesRead = new AtomicLong();
    private final AtomicLong commands = new AtomicLong();
    private final AtomicInteger active = new AtomicInteger();
    private final List<Socket> sockets = new ArrayList<>();
    private volatile boolean open = true;

    Lo100StorageServer(ServerSocket server, InetAddress peer, ImageSource image, Listener listener,
            Consumer<String> trace) {
        this.server = server;
        this.peer = peer;
        this.image = image;
        this.listener = listener;
        this.trace = trace;
    }

    void start() {
        Thread t = new Thread(this::acceptLoop, "lo100-storage-accept");
        t.setDaemon(true);
        t.start();
    }

    int port() {
        return server.getLocalPort();
    }

    long bytesRead() {
        return bytesRead.get();
    }

    long commands() {
        return commands.get();
    }

    int activeConnections() {
        return active.get();
    }

    private void acceptLoop() {
        while (open) {
            Socket s;
            try {
                s = server.accept();
            } catch (IOException e) {
                return;
            }
            if (!peer.equals(s.getInetAddress())) {
                closeQuietly(s);
                continue;
            }
            synchronized (sockets) {
                if (!open || sockets.size() >= MAX_CONNECTIONS) {
                    closeQuietly(s);
                    continue;
                }
                sockets.add(s);
            }
            Thread t = new Thread(() -> serve(s), "lo100-storage-conn");
            t.setDaemon(true);
            t.start();
        }
    }

    private void serve(Socket s) {
        String reason = null;
        boolean announced = false;
        active.incrementAndGet();
        try {
            s.setTcpNoDelay(true);
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16));
            OutputStream out = s.getOutputStream();
            byte[] setup = new byte[Lo100StorageProtocol.SETUP_LENGTH];
            in.readFully(setup);
            Lo100StorageProtocol.Setup su = Lo100StorageProtocol.parseSetup(setup);
            trace("setup index=" + su.shareIndex + " type=" + su.shareType + " path=" + su.path);
            if (su.shareType == Lo100StorageProtocol.SETUP_DISCOVERY || su.shareType == 0xFF
                    || (su.shareIndex != 0 && su.shareIndex != Lo100StorageProtocol.SHARE_UNDEFINED)) {
                throw new IOException(Messages.t("media.lo100.unknown_share", String.valueOf(su.shareIndex),
                        String.valueOf(su.shareType)));
            }
            out.write(Lo100StorageProtocol.setupResponse());
            out.flush();
            announced = true;
            listener.onBmcConnected(su.path);
            commandLoop(in, out);
        } catch (EOFException e) {
            if (!announced) {
                reason = Messages.t("media.lo100.storage_closed");
            }
        } catch (IOException | RuntimeException e) {
            if (open) {
                reason = Messages.t("media.lo100.interrupted", e.getMessage());
            }
        } finally {
            active.decrementAndGet();
            synchronized (sockets) {
                sockets.remove(s);
            }
            closeQuietly(s);
            if (announced) {
                listener.onBmcDisconnected(reason);
            }
        }
    }

    private void commandLoop(DataInputStream in, OutputStream out) throws IOException {
        Lo100CdTarget target = new Lo100CdTarget(image, bytesRead);
        byte[] hdr = new byte[Lo100StorageProtocol.HEADER_LENGTH];
        int seq = 0;
        while (open) {
            int first = in.read();
            if (first < 0) {
                return;
            }
            hdr[0] = (byte) first;
            in.readFully(hdr, 1, hdr.length - 1);
            int cdbLen = Lo100StorageProtocol.le32(hdr, 8);
            int allocation = Lo100StorageProtocol.le32(hdr, 24);
            int dataOut = Lo100StorageProtocol.le32(hdr, 28);
            int unit = hdr[57] & 0xFF;
            int kind = hdr[58] & 0xFF;
            int flags = hdr[63] & 0xFF;
            if (cdbLen < 0 || cdbLen > Lo100StorageProtocol.MAX_CDB) {
                throw new IOException("longueur de commande invraisemblable : " + cdbLen);
            }
            if (kind != 0 && kind != 0xFF) {
                throw new IOException("type de paquet inattendu : " + kind);
            }
            byte[] cdb = new byte[cdbLen];
            in.readFully(cdb);
            if (unit == 0xFF || kind == 0xFF) {
                trace("reset");
                target.reset(); // réinitialisation de bus : pas de réponse
                continue;
            }
            if (dataOut > 0 && (flags & Lo100StorageProtocol.CMD_NO_DATA_OUT) == 0) {
                readDataOut(in, dataOut);
            }
            Lo100CdTarget.Result r = target.execute(cdb, allocation);
            commands.incrementAndGet();
            trace("cdb " + hex(cdb) + " alloc=" + allocation + " out=" + dataOut + " unit=" + unit + " flags=0x"
                    + Integer.toHexString(flags) + " -> status=" + r.status + " data=" + r.data.length);
            seq = respond(out, seq, r);
            listener.onProgress(bytesRead.get());
        }
    }

    /** Lit (et ignore : le média est en lecture seule) les paquets de données sortantes d'une commande. */
    private static void readDataOut(DataInputStream in, int expected) throws IOException {
        if (expected > Lo100StorageProtocol.MAX_DATA_OUT) {
            throw new IOException(Messages.t("media.lo100.out_long", String.valueOf(expected)));
        }
        byte[] h = new byte[Lo100StorageProtocol.HEADER_LENGTH];
        byte[] chunk = new byte[Lo100StorageProtocol.CHUNK];
        int total = 0;
        boolean last = false;
        while (!last) {
            in.readFully(h);
            int n = Lo100StorageProtocol.le32(h, 8);
            if (n < 0 || n > Lo100StorageProtocol.CHUNK || total + n > Lo100StorageProtocol.MAX_DATA_OUT) {
                throw new IOException(Messages.t("media.lo100.out_bad", String.valueOf(n)));
            }
            in.readFully(chunk, 0, n);
            total += n;
            last = (h[62] & Lo100StorageProtocol.FLAG_LAST) != 0;
        }
        if (total != expected) {
            throw new IOException(Messages.t("media.lo100.out_size", String.valueOf(total), String.valueOf(expected)));
        }
    }

    /** Émet les paquets de données puis le paquet d'état ; renvoie le prochain numéro de séquence. */
    private static int respond(OutputStream out, int seq, Lo100CdTarget.Result r) throws IOException {
        int total = r.data.length;
        int chunks = (total + Lo100StorageProtocol.CHUNK - 1) / Lo100StorageProtocol.CHUNK;
        byte[] buf = new byte[chunks * Lo100StorageProtocol.HEADER_LENGTH + total
                + Lo100StorageProtocol.HEADER_LENGTH + 1];
        int o = 0;
        int off = 0;
        for (int c = 0; c < chunks; c++) {
            int n = Math.min(Lo100StorageProtocol.CHUNK, total - off);
            Lo100StorageProtocol.putHeader(buf, o, n, seq++, total, Lo100StorageProtocol.PKT_DATA_IN, off + n == total);
            o += Lo100StorageProtocol.HEADER_LENGTH;
            System.arraycopy(r.data, off, buf, o, n);
            o += n;
            off += n;
        }
        Lo100StorageProtocol.putHeader(buf, o, 1, seq++, total, Lo100StorageProtocol.PKT_STATUS, true);
        o += Lo100StorageProtocol.HEADER_LENGTH;
        buf[o++] = (byte) r.status;
        out.write(buf, 0, o);
        out.flush();
        return seq;
    }

    private void trace(String s) {
        if (trace != null) {
            trace.accept(s);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        }
        return sb.toString();
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // fermeture best effort
        }
    }

    /** Arrête l'écoute et ferme les connexions du BMC ; ne ferme pas l'image. Idempotent. */
    @Override
    public void close() {
        open = false;
        try {
            server.close();
        } catch (IOException ignored) {
            // fermeture best effort
        }
        List<Socket> copy;
        synchronized (sockets) {
            copy = new ArrayList<>(sockets);
        }
        for (Socket s : copy) {
            closeQuietly(s);
        }
    }
}
