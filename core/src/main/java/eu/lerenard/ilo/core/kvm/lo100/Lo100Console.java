package eu.lerenard.ilo.core.kvm.lo100;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.IloSessionContext;
import eu.lerenard.ilo.core.kvm.ConsoleBusyException;
import eu.lerenard.ilo.core.kvm.ConsoleFactory;
import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameSink;
import eu.lerenard.ilo.core.web.Lo100Web;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Console distante du LO100 (protocole « Mahogany » de ServerEngines) : authentification Digest sur
 * {@code /kvms.html} pour obtenir le jeton {@code httpdata}, connexion TCP au port 80 du BMC, poignée de main,
 * vidéo VGA décodée par {@link Lo100Screen}, clavier (usages HID) et souris absolue. Voir
 * {@code docs/protocol-lo100.md}.
 *
 * <p>Console occupée : si une autre session détient le contrôle, {@link ConsoleMode#NEW} lève
 * {@link ConsoleBusyException} (partage possible : {@link ConsoleMode#SHARE}, lecture seule) ;
 * {@link ConsoleMode#SEIZE} demande explicitement le contrôle total à l'autre session.
 */
public final class Lo100Console implements ConsoleFactory {
    private static final int HANDSHAKE_TIMEOUT_S = 20;
    private static final int CONTROL_TIMEOUT_S = 6;
    private static final long BLINK_PERIOD_MS = 500;
    private static final boolean DEBUG = Boolean.getBoolean("lo100.debug");

    public Lo100Console() {
    }

    @Override
    public ConsoleSession open(IloSessionContext ctx, FrameSink sink, ConsoleMode mode) throws IOException {
        WebSession web = ctx.newWebSession();
        Lo100Link link = null;
        try {
            if (!(web instanceof Lo100Web)) {
                throw new IloException("Session web LO100 attendue");
            }
            link = Lo100Link.connect(ctx, (Lo100Web) web);
            Session s = new Session(link, sink, mode == null ? ConsoleMode.NEW : mode);
            try {
                s.start();
            } catch (IOException | RuntimeException e) {
                s.abort();
                throw e;
            }
            return s;
        } catch (IOException | RuntimeException e) {
            if (link != null) {
                link.close();
            }
            throw e;
        } finally {
            web.close();
        }
    }

    /** Session ouverte : un thread de lecture, un thread de clignotement du texte. */
    static final class Session implements ConsoleSession, Lo100Reader.Handler {
        private final Lo100Link link;
        private final FrameSink sink;
        private final ConsoleMode mode;
        private final Lo100Reader reader;
        private final CountDownLatch handshake = new CountDownLatch(1);
        private final CountDownLatch control = new CountDownLatch(1);
        private final Object inputLock = new Object();
        private final Lo100Keys keys = new Lo100Keys(this::sendInput);
        private final Lo100Mouse mouse = new Lo100Mouse(this::send);

        private volatile boolean open;
        private volatile boolean hasControl;
        private volatile Lo100Reader.MultiUser first;
        private boolean closeNotified;
        private IOException failure;

        Session(Lo100Link link, FrameSink sink, ConsoleMode mode) throws IOException {
            this.link = link;
            this.sink = sink;
            this.mode = mode;
            this.reader = new Lo100Reader(link, sink, this, () -> open);
        }

        void start() throws IOException {
            open = true;
            Thread t = new Thread(this::readLoop, "lo100-kvm");
            t.setDaemon(true);
            t.start();
            Thread b = new Thread(this::blinkLoop, "lo100-blink");
            b.setDaemon(true);
            b.start();
            try {
                if (!handshake.await(HANDSHAKE_TIMEOUT_S, TimeUnit.SECONDS)) {
                    throw new IOException(Messages.t("kvm.lo100.no_handshake"));
                }
                if (first == null) {
                    throw failure != null ? failure : new IOException(Messages.t("kvm.lo100.closed_handshake"));
                }
                Lo100Reader.MultiUser m = first;
                if (m.status() == Lo100Reader.MultiUser.EPHEMERAL
                        || m.status() == Lo100Reader.MultiUser.FORCIBLE_DISCONNECT) {
                    throw new IOException(Messages.t("kvm.lo100.refused"));
                }
                if (!hasControl) {
                    if (m.otherHasControl() && mode == ConsoleMode.NEW) {
                        String u = m.otherUser();
                        throw new ConsoleBusyException(u == null || u.isEmpty() ? Messages.t("kvm.lo100.busy") : Messages.t("kvm.lo100.busy_by", u),
                                true);
                    }
                    if (mode != ConsoleMode.SHARE && m.canTakeFullControl()) {
                        control.await(CONTROL_TIMEOUT_S, TimeUnit.SECONDS);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Ouverture de la console interrompue");
            }
            sink.onStatus("control", hasControl ? "full" : "view-only");
            sink.onConnected();
        }

        void abort() {
            open = false;
            link.disconnect();
        }

        private void readLoop() {
            String reason = null;
            try {
                while (open && reader.readMessage()) {
                    // un message par tour
                }
                if (open) {
                    reason = Messages.t("kvm.lo100.closed_by_bmc");
                }
            } catch (IOException | RuntimeException e) {
                if (open) {
                    failure = e instanceof IOException ? (IOException) e : new IOException(e);
                    reason = "Console interrompue : " + e.getMessage();
                }
            }
            handshake.countDown();
            if (open) {
                finish(reason);
            }
        }

        private void blinkLoop() {
            Lo100Screen screen = reader.screen();
            while (open) {
                try {
                    Thread.sleep(BLINK_PERIOD_MS);
                } catch (InterruptedException e) {
                    return;
                }
                if (open && screen != null) {
                    screen.toggleBlink();
                }
            }
        }

        private void finish(String reason) {
            open = false;
            link.close();
            notifyClosed(reason);
        }

        private void notifyClosed(String reason) {
            synchronized (this) {
                if (closeNotified) {
                    return;
                }
                closeNotified = true;
            }
            sink.onClosed(reason);
        }

        // --- messages du BMC ---------------------------------------------------------------------------------

        @Override
        public void onFirmwareVersion(String version) {
            sink.onStatus("firmware", version);
        }

        @Override
        public void onPrivileges(boolean keyboard, boolean video, boolean mouse, boolean storage) {
            StringBuilder rights = new StringBuilder();
            rights.append(keyboard ? Messages.t("kvm.lo100.right.keyboard") + " " : "")
                    .append(video ? Messages.t("kvm.lo100.right.video") + " " : "")
                    .append(mouse ? Messages.t("kvm.lo100.right.mouse") + " " : "")
                    .append(storage ? Messages.t("kvm.lo100.right.media") : "");
            sink.onStatus("privileges", rights.toString().trim());
            if (!keyboard || !mouse) {
                sink.onStatus("input", Messages.t("kvm.lo100.missing_rights", (keyboard ? "" : Messages.t("kvm.lo100.right.keyboard") + " ") + (mouse ? "" : Messages.t("kvm.lo100.right.mouse"))));
            }
        }

        @Override
        public void onMultiUserState(Lo100Reader.MultiUser m) {
            boolean firstTime = first == null;
            boolean full = m.status() == Lo100Reader.MultiUser.FULL_CONTROL;
            if (DEBUG) {
                System.err.println("lo100: MultiUserState flags=0x" + Integer.toHexString(m.flags) + " status=" + m.status()
                        + " users=" + java.util.Arrays.toString(m.names) + " uflags=" + java.util.Arrays.toString(m.userFlags));
            }
            if (firstTime) {
                first = m;
                // La demande de contrôle doit précéder les autres requêtes : envoyée après la demande de mode
                // vidéo, le BMC n'y répond pas (observé en direct).
                boolean busy = m.otherHasControl() && mode == ConsoleMode.NEW;
                if (m.status() == Lo100Reader.MultiUser.VIEW_ONLY && !busy && mode != ConsoleMode.SHARE
                        && m.canTakeFullControl()) {
                    send(Lo100Wire.requestPrimaryControl());
                }
                if (!full) {
                    send(Lo100Wire.requestKeyIndicators());
                }
            }
            boolean gained;
            boolean lost;
            synchronized (inputLock) {
                gained = full && !hasControl;
                lost = !full && hasControl;
                if (gained) {
                    mouse.beginControl();
                } else if (lost) {
                    keys.clear();
                    mouse.reset();
                }
                hasControl = full;
            }
            if (firstTime) {
                send(Lo100Wire.requestVesaMode());
            }
            if (gained) {
                if (!firstTime) {
                    sink.onStatus("control", "full");
                }
            } else if (lost) {
                sink.onStatus("control", "view-only");
                sink.onSeized();
            }
            StringBuilder u = new StringBuilder();
            for (int i = 0; i < m.names.length; i++) {
                if ((m.userFlags[i] & Lo100Reader.MultiUser.USER_VALID) != 0) {
                    if (u.length() > 0) {
                        u.append(", ");
                    }
                    u.append(m.names[i]);
                }
            }
            sink.onStatus("users", u.toString());
            if (firstTime) {
                handshake.countDown();
            }
            if (full) {
                control.countDown();
            }
        }

        @Override
        public void onServerDisconnect(int reason, String message) {
            finish(message == null || message.isEmpty() ? Messages.t("kvm.lo100.disconnected_code", String.valueOf(reason))
                    : Messages.t("kvm.lo100.disconnected_msg", message));
        }

        @Override
        public void onStandbyPower() {
            synchronized (inputLock) {
                mouse.resize(0, 0, false);
            }
            sink.onStatus("video", Messages.t("kvm.no_video"));
        }

        @Override
        public void onVideoMode(int width, int height) {
            synchronized (inputLock) {
                mouse.resize(width, height, open && hasControl);
            }
            sink.onStatus("video", width + "x" + height);
        }

        @Override
        public void onKeyIndicators(boolean caps, boolean num, boolean scroll) {
            synchronized (inputLock) {
                keys.setCapsLock(caps);
            }
        }

        // --- entrées ---------------------------------------------------------------------------------------------

        private void send(byte[] m) {
            try {
                link.send(m);
            } catch (IOException e) {
                if (open) {
                    finish("Console interrompue : " + e.getMessage());
                }
            }
        }

        private void sendInput(byte[] message) {
            if (open && hasControl) {
                send(message);
            }
        }

        @Override
        public void keyDown(int hidUsage) {
            synchronized (inputLock) {
                if (open && hasControl) {
                    keys.setKey(hidUsage, true);
                }
            }
        }

        @Override
        public void keyUp(int hidUsage) {
            synchronized (inputLock) {
                if (open && hasControl) {
                    keys.setKey(hidUsage, false);
                }
            }
        }

        @Override
        public void releaseAllKeys() {
            synchronized (inputLock) {
                if (open && hasControl) {
                    keys.releaseAll();
                }
            }
        }

        @Override
        public void typeText(String text) {
            synchronized (inputLock) {
                if (open && hasControl) {
                    keys.typeText(text);
                }
            }
        }

        @Override
        public void ctrlAltDel() {
            synchronized (inputLock) {
                if (open && hasControl) {
                    keys.ctrlAltDel();
                }
            }
        }

        @Override
        public void mouseMove(int dx, int dy) {
            synchronized (inputLock) {
                if (open && hasControl) {
                    mouse.move(dx, dy);
                }
            }
        }

        @Override
        public void mouseButton(int button, boolean down) {
            synchronized (inputLock) {
                if (open && hasControl) {
                    mouse.button(button, down);
                }
            }
        }

        @Override
        public void refresh() {
            if (open) {
                send(Lo100Wire.requestVesaMode());
            }
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() {
            synchronized (inputLock) {
                if (open) {
                    if (hasControl) {
                        keys.releaseAll();
                        mouse.releaseButtons();
                        send(Lo100Wire.relinquishFullControl());
                    }
                    open = false;
                    link.disconnect();
                }
            }
            notifyClosed(null);
        }
    }
}
