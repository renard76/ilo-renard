/*
 * Comportement inspiré de Firstlight (Copyright 2026 Benjamin Dittmaier, Apache-2.0, https://github.com/ThatIsCraZy/Firstlight)
 * et vérifié contre l'applet Java de l'iLO 3. Voir THIRD_PARTY_NOTICES.md et docs/protocol-ilo3.md.
 */
package eu.lerenard.ilo.core.vmedia;

import eu.lerenard.ilo.core.i18n.Messages;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;

/**
 * Lecteur de CD-ROM virtuel partagé par iLO 2 et iLO 3, après leur poignée de main respective. Il répond aux CDB
 * que l'iLO envoie (voir {@link ScsiCdTarget}), émet un keepalive en l'absence de requête pendant 1 s, répond aux
 * messages de synchronisation {@code 0xFE} et ne lit l'image qu'en lecture seule.
 *
 * <p>{@link #close()} envoie le drapeau de déconnexion, ferme la socket, l'image (cette classe en prend la
 * propriété) et la session web associée.
 */
final class Ilo3VirtualCd implements VirtualCd {
    private final InputStream in;
    private final OutputStream out;
    private final ImageSource image;
    private final Listener listener;
    private final Closeable[] resources;
    private final ScsiCdTarget target;
    private final Object writeLock = new Object();
    private volatile boolean open = true;

    /**
     * @param in flux de requêtes de l'iLO ; doit lever {@link SocketTimeoutException} après 1 s d'inactivité
     *     (c'est le comportement d'une socket avec {@code setSoTimeout(1000)})
     * @param resources fermées par {@link #close()} (socket, session web…)
     */
    Ilo3VirtualCd(InputStream in, OutputStream out, ImageSource image, Listener listener, Closeable... resources) {
        this.in = in;
        this.out = out;
        this.image = image;
        this.listener = listener;
        this.resources = resources;
        this.target = new ScsiCdTarget(image, out);
    }

    void start() {
        listener.onConnected();
        Thread thread = new Thread(this::run, "ilo-vmedia");
        thread.setDaemon(true);
        thread.start();
    }

    /** Boucle de service, exécutée par le thread du média (visible pour les tests). */
    void run() {
        byte[] req = new byte[12];
        int have = 0;
        String reason = null;
        try {
            while (open) {
                int n;
                try {
                    n = in.read(req, have, 12 - have);
                } catch (SocketTimeoutException e) {
                    synchronized (writeLock) {
                        if (!open) {
                            break;
                        }
                        out.write(ScsiCdTarget.headerBytes(ScsiCdTarget.FLAG_KEEPALIVE, 0, 0, 0, 0, 0));
                        out.flush();
                    }
                    continue;
                }
                if (n < 0) {
                    reason = Messages.t("media.closed_by_ilo");
                    break;
                }
                have += n;
                if (have < 12) {
                    continue;
                }
                have = 0;
                if ((req[0] & 0xFF) == 0xFE) {
                    byte[] h = ScsiCdTarget.headerBytes(0, 0, 0, 0, 0, 0);
                    System.arraycopy(req, 4, h, 8, 8);
                    synchronized (writeLock) {
                        if (!open) {
                            break;
                        }
                        out.write(h);
                        out.flush();
                    }
                    continue;
                }
                boolean keep;
                synchronized (writeLock) {
                    if (!open) {
                        break;
                    }
                    keep = target.process(req);
                }
                listener.onProgress(target.bytesRead());
                if (!keep) {
                    break;
                }
            }
        } catch (IOException | RuntimeException e) {
            if (open) {
                reason = Messages.t("media.interrupted", e.getMessage());
            }
        }
        if (beginClose()) {
            finish(reason);
        }
    }

    private synchronized boolean beginClose() {
        if (!open) {
            return false;
        }
        open = false;
        return true;
    }

    private void finish(String reason) {
        closeResources();
        listener.onClosed(reason);
    }

    private void closeResources() {
        try {
            image.close();
        } catch (IOException ignored) {
            // fermeture best effort
        }
        for (Closeable c : resources) {
            try {
                c.close();
            } catch (IOException | RuntimeException ignored) {
                // fermeture best effort
            }
        }
    }

    @Override
    public boolean isOpen() {
        return open;
    }

    /** Octets de l'image lus par l'hôte jusqu'ici. */
    @Override
    public long bytesRead() {
        return target.bytesRead();
    }

    @Override
    public String diagnostics() {
        return target.diagnostics();
    }

    /** Déconnecte le média (drapeau de déconnexion), ferme la socket, l'image et la session web. Idempotent. */
    @Override
    public void close() {
        if (!beginClose()) {
            return;
        }
        synchronized (writeLock) {
            try {
                out.write(ScsiCdTarget.headerBytes(ScsiCdTarget.FLAG_DISCONNECT, 0, 0, 0, 0, 0));
                out.flush();
            } catch (IOException ignored) {
                // l'iLO a pu fermer avant nous
            }
        }
        finish(null);
    }
}
