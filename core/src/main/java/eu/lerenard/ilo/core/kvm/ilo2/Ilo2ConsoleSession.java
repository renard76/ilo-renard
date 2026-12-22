package eu.lerenard.ilo.core.kvm.ilo2;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameSink;
import eu.lerenard.ilo.core.kvm.dvc.DvcDecoder;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Console iLO 2 ouverte : socket TCP (port 23) chiffrée par RC4, flux vidéo DVC, clavier, souris.
 * Voir {@code docs/protocol-ilo2.md}. {@link #close()} ferme la socket puis la session web (logout).
 */
final class Ilo2ConsoleSession implements ConsoleSession {
    private static final int KEEPALIVE_MS = 30_000;
    private static final int READ_TIMEOUT_MS = 1_000;

    private final WebSession web;
    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final FrameSink sink;
    private final Ilo2ConsoleParams params;
    private final Ilo2Rc4 encrypt;
    private final Ilo2Rc4 decrypt;
    private final Object sendLock = new Object();
    private final Ilo2Keyboard keyboard = new Ilo2Keyboard();
    private final DvcDecoder decoder;
    private final AtomicBoolean open = new AtomicBoolean(true);
    private final Object lifeLock = new Object();
    private volatile boolean uiDirty;

    // État du lecteur (un seul thread à la fois : poignée de main puis thread de lecture).
    private boolean dvcMode;
    private boolean dvcEncrypted;
    private int escState;

    private final Ilo2Console.DvcTap tap;
    Ilo2ConsoleSession(WebSession web, Socket socket, Ilo2ConsoleParams params, FrameSink sink,
            Ilo2Console.DvcTap tap) throws IOException {
        this.tap = tap;
        this.web = web;
        this.socket = socket;
        this.params = params;
        this.in = socket.getInputStream();
        this.out = socket.getOutputStream();
        this.sink = new Events(sink);
        this.encrypt = params.encrypted ? new Ilo2Rc4(params.encryptSeed) : null;
        this.decrypt = params.encrypted ? new Ilo2Rc4(params.decryptSeed) : null;
        this.decoder = new DvcDecoder(this.sink, new DvcDecoder.Control() {
            @Override
            public void requestRefresh() {
                refresh();
            }

            @Override
            public void changeKey() {
                synchronized (sendLock) {
                    if (encrypt != null) {
                        encrypt.updateKey();
                    }
                }
                if (decrypt != null) {
                    decrypt.updateKey();
                }
            }
        });
    }

    /** Relais vers le récepteur de l'appelant, avec les effets propres à la connexion. */
    private final class Events implements FrameSink {
        private final FrameSink target;

        Events(FrameSink target) {
            this.target = target;
        }

        @Override
        public void onConnected() {
            target.onConnected();
        }

        @Override
        public void onResize(int width, int height) {
            screenWidth = width;
            screenHeight = height;
            target.onResize(width, height);
        }

        @Override
        public void onBlock(int x, int y, int w, int h, int[] argb) {
            target.onBlock(x, y, w, h, argb);
        }

        @Override
        public void onStatus(String field, String text) {
            target.onStatus(field, text);
            if ("text".equals(field) && "No Video".equals(text)) {
                target.onResize(0, 0);
            }
        }

        @Override
        public void onSeized() {
            target.onSeized();
            terminate("Console prise par un autre client");
        }

        @Override
        public void onClosed(String reasonOrNull) {
            target.onClosed(reasonOrNull);
        }
    }

    /**
     * Envoie la chaîne de connexion puis attend le déclencheur {@code ESC [ R} / {@code ESC [ r} : le
     * récepteur reçoit alors {@code onConnected}. Les octets vidéo déjà reçus sont décodés.
     */
    void handshake(int timeoutMs) throws IOException {
        byte[] login = params.loginString();
        byte[] first;
        if (params.encrypted) {
            first = new byte[6 + login.length];
            first[0] = (byte) 0xFF;
            first[1] = (byte) 0xC0;
            first[2] = (byte) (params.keyIndex >>> 24);
            first[3] = (byte) (params.keyIndex >>> 16);
            first[4] = (byte) (params.keyIndex >>> 8);
            first[5] = (byte) params.keyIndex;
            System.arraycopy(login, 0, first, 6, login.length);
            synchronized (sendLock) {
                encrypt.xor(first, 6, login.length);
                out.write(first);
                out.flush();
            }
        } else {
            synchronized (sendLock) {
                out.write(login);
                out.flush();
            }
        }
        socket.setSoTimeout(READ_TIMEOUT_MS);
        long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
        byte[] buf = new byte[4096];
        while (!dvcMode) {
            if (System.nanoTime() > deadline) {
                throw new IOException(Messages.t("kvm.ilo2.video_timeout"));
            }
            int n;
            try {
                n = in.read(buf);
            } catch (SocketTimeoutException e) {
                continue;
            }
            if (n < 0) {
                throw new IOException(Messages.t("kvm.ilo2.closed_before_video"));
            }
            process(buf, n);
        }
    }

    /** Démarre les threads de lecture et de maintien de session (après {@link #handshake}). */
    void start() {
        Thread reader = new Thread(this::readLoop, "ilo2-console-reader");
        reader.setDaemon(true);
        reader.start();
        Thread keepAlive = new Thread(this::keepAliveLoop, "ilo2-console-keepalive");
        keepAlive.setDaemon(true);
        keepAlive.start();
    }

    private void readLoop() {
        byte[] buf = new byte[4096];
        String reason = null;
        try {
            while (open.get()) {
                int n;
                try {
                    n = in.read(buf);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                if (n < 0) {
                    reason = Messages.t("kvm.closed_by_ilo");
                    break;
                }
                process(buf, n);
            }
        } catch (IOException e) {
            reason = open.get() ? "Erreur de lecture : " + e.getMessage() : null;
        } catch (RuntimeException e) {
            reason = Messages.t("kvm.ilo2.decode_error", e);
        }
        terminate(reason);
    }

    private void process(byte[] buf, int n) throws IOException {
        byte[] plain = tap != null ? new byte[n] : null;
        int plainLen = 0;
        for (int i = 0; i < n; i++) {
            int b = buf[i] & 0xFF;
            if (dvcMode) {
                if (dvcEncrypted) {
                    b ^= decrypt.next();
                }
                if (plain != null) {
                    plain[plainLen++] = (byte) b;
                }
                decoder.feed(b);
            } else if (b == 0x1B) {
                escState = 1;
            } else if (escState == 1 && b == '[') {
                escState = 2;
            } else if (escState == 2 && (b == 'R' || b == 'r')) {
                if (b == 'R' && decrypt == null) {
                    // 'R' annonce un flux chiffré : sans clés INFOB, la suite est indéchiffrable.
                    throw new IOException(Messages.t("kvm.ilo2.rc4_no_key"));
                }
                dvcMode = true;
                dvcEncrypted = b == 'R';
                sink.onStatus("1", dvcEncrypted ? "DVC Mode (RC4-128 bit)" : "DVC Mode (no encryption)");
                sink.onConnected();
            } else {
                escState = 0;
            }
        }
        if (plain != null && plainLen > 0) {
            tap.onDvcBytes(plain, 0, plainLen);
        }
    }

    private void keepAliveLoop() {
        while (open.get()) {
            synchronized (lifeLock) {
                try {
                    lifeLock.wait(KEEPALIVE_MS);
                } catch (InterruptedException e) {
                    return;
                }
            }
            if (!open.get()) {
                return;
            }
            if (uiDirty) {
                uiDirty = false;
                send("\u001b[(");
            } else {
                send("\u001b[&");
            }
        }
    }

    private void send(String s) {
        transmit(s.getBytes(StandardCharsets.ISO_8859_1));
    }

    private volatile int screenWidth;
    private volatile int screenHeight;
    private volatile boolean absoluteMouse;
    private int lastAbsX = -1;
    private int lastAbsY = -1;

    private void transmit(byte[] data) {
        if (data.length == 0 || !open.get()) {
            return;
        }
        String failure = null;
        synchronized (sendLock) {
            byte[] b = data.clone();
            if (encrypt != null) {
                encrypt.xor(b, 0, b.length);
            }
            try {
                out.write(b);
                out.flush();
            } catch (IOException e) {
                failure = "Erreur d'envoi : " + e.getMessage();
            }
        }
        if (failure != null) {
            terminate(failure);
        }
    }

    /** Fin de session, une seule fois : socket, logout web, puis {@code onClosed}. */
    private void terminate(String reason) {
        if (!open.getAndSet(false)) {
            return;
        }
        synchronized (lifeLock) {
            lifeLock.notifyAll();
        }
        try {
            socket.close();
        } catch (IOException ignored) {
            // déjà fermée
        }
        try {
            web.close();
        } finally {
            sink.onClosed(reason);
        }
    }

    @Override
    public void keyDown(int hidUsage) {
        String s;
        synchronized (keyboard) {
            s = keyboard.keyDown(hidUsage);
        }
        if (!s.isEmpty()) {
            uiDirty = true;
            send(s);
        }
    }

    @Override
    public void keyUp(int hidUsage) {
        synchronized (keyboard) {
            keyboard.keyUp(hidUsage);
        }
    }

    @Override
    public void releaseAllKeys() {
        synchronized (keyboard) {
            keyboard.reset();
        }
    }

    @Override
    public void typeText(String text) {
        String s = Ilo2Keyboard.textBytes(text);
        if (!s.isEmpty()) {
            uiDirty = true;
            send(s);
        }
    }

    /**
     * {@code dy} est positif vers le bas (convention d'écran). L'applet HP envoie la valeur inverse
     * (position précédente moins position courante) : positif = vers le haut.
     */
    @Override
    public void mouseMove(int dx, int dy) {
        dx = Math.max(-1016, Math.min(1016, dx));
        dy = Math.max(-1016, Math.min(1016, -dy));
        uiDirty = true;
        while (dx != 0 || dy != 0) {
            int sx = Math.max(-128, Math.min(127, dx));
            int sy = Math.max(-128, Math.min(127, dy));
            transmit(new byte[] {(byte) 0xFF, (byte) 0xD0, (byte) sx, (byte) sy});
            dx -= sx;
            dy -= sy;
        }
    }

    @Override
    public boolean supportsAbsoluteMouse() {
        return true;
    }

    /**
     * « High Performance Mouse » de l'applet HP : {@code FF D5 01} (absolu) ou {@code FF D5 02} (relatif). L'hôte doit
     * suivre un pointeur absolu (Windows Server 2000 SP3 et suivants nativement ; Linux avec le pilote HP).
     */
    @Override
    public void setAbsoluteMouse(boolean absolute) {
        if (absoluteMouse == absolute) {
            return;
        }
        absoluteMouse = absolute;
        uiDirty = true;
        transmit(new byte[] {(byte) 0xFF, (byte) 0xD5, (byte) (absolute ? 1 : 2)});
    }

    /** Paquet étendu de l'applet ({@code mouse_protocol} 1) : déplacement relatif puis position 0..3000, grand-boutiste. */
    @Override
    public void mouseMoveTo(int x, int y) {
        int w = screenWidth;
        int h = screenHeight;
        if (!absoluteMouse || w <= 0 || h <= 0) {
            return;
        }
        x = Math.max(0, Math.min(w - 1, x));
        y = Math.max(0, Math.min(h - 1, y));
        int ax = 3000 * x / w;
        int ay = 3000 * y / h;
        int dx = Math.max(-128, Math.min(127, lastAbsX < 0 ? 0 : x - lastAbsX));
        int dy = Math.max(-128, Math.min(127, lastAbsY < 0 ? 0 : -(y - lastAbsY)));
        lastAbsX = x;
        lastAbsY = y;
        uiDirty = true;
        transmit(new byte[] {(byte) 0xFF, (byte) 0xD0, (byte) dx, (byte) dy,
            (byte) (ax >> 8), (byte) ax, (byte) (ay >> 8), (byte) ay});
    }

    @Override
    public void mouseButton(int button, boolean down) {
        // Codes de l'applet (MouseSync) : gauche 4, milieu 2, droit 1.
        int code = button == 1 ? 4 : button == 2 ? 1 : button == 3 ? 2 : 0;
        if (code == 0) {
            return;
        }
        uiDirty = true;
        transmit(new byte[] {(byte) 0xFF, (byte) (down ? 0xD1 : 0xD2), (byte) code});
    }

    @Override
    public void ctrlAltDel() {
        uiDirty = true;
        send(Ilo2Keyboard.CTRL_ALT_DEL);
    }

    @Override
    public void refresh() {
        send("\u001b[~");
    }

    @Override
    public boolean isOpen() {
        return open.get();
    }

    @Override
    public void close() {
        terminate(null);
    }

    /** Fermeture après un échec de poignée de main : sans notification {@code onClosed}. */
    void abort() {
        if (open.getAndSet(false)) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // déjà fermée
            }
        }
    }
}
