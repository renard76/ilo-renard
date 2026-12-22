/*
 * Comportement inspiré de Firstlight (Copyright 2026 Benjamin Dittmaier, Apache-2.0, https://github.com/ThatIsCraZy/Firstlight)
 * et vérifié contre l'applet Java de l'iLO 3. Voir THIRD_PARTY_NOTICES.md et docs/protocol-ilo3.md.
 */
package eu.lerenard.ilo.core.kvm.ilo3;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.IloSessionContext;
import eu.lerenard.ilo.core.kvm.ConsoleBusyException;
import eu.lerenard.ilo.core.kvm.ConsoleFactory;
import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameSink;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Console distante d'un iLO 3 : protocole IRC v1 sur le port {@code rc_port} (17990 par défaut) de
 * {@code /json/rc_info}. Voir {@code docs/protocol-ilo3.md}.
 *
 * <p>Deux connexions TCP vers {@code rc_port} : le canal KVM (vidéo DVC chiffrée en RC4/AES selon les
 * annonces du flux, entrées clavier/souris) et le canal de commandes (état d'alimentation, santé, code POST,
 * notifications). Chaque connexion commence par l'octet serveur {@code 0x50}, puis une requête de 34 octets
 * (commande 16 bits petit-boutiste, clé de session de 32 octets masquée par XOR avec le texte de
 * {@code enc_key}), réponse d'un octet.
 */
public final class Ilo3Console implements ConsoleFactory {
    private static final int TIMEOUT_MS = 15000;
    private static final int TEXT_REPORT_INTERVAL_MS = 55;

    interface TextOutput {
        void keyDown(int hidUsage);
        void keyUp(int hidUsage);
        void releaseAllKeys();
        boolean isOpen();
    }
    @FunctionalInterface
    interface TextPacer {
        boolean pause(int milliseconds);
    }

    /**
     * Envoie le texte dans l'ordre avec une cadence liée au nombre de rapports HID. Sur le ML110 G7 de test,
     * 60 caractères minuscules envoyés à 15 ms d'intervalle ont continué à apparaître pendant environ 6,3 s
     * (≈105 ms pour deux rapports) ; 55 ms par rapport garde une petite marge, et les caractères avec Maj
     * reçoivent le double de temps.
     */
    static void sendText(String text, TextOutput output, TextPacer pacer) {
        for (int i = 0; i < text.length() && output.isOpen(); i++) {
            int[] key = HidKeys.fromChar(text.charAt(i));
            if (key == null) {
                continue;
            }
            if (key[1] != 0 && !sendTextKey(output, pacer, 0xE1, true)) {
                return;
            }
            if (!sendTextKey(output, pacer, key[0], true) || !sendTextKey(output, pacer, key[0], false)) {
                return;
            }
            if (key[1] != 0 && !sendTextKey(output, pacer, 0xE1, false)) {
                return;
            }
        }
    }

    private static boolean sendTextKey(TextOutput output, TextPacer pacer, int hidUsage, boolean down) {
        if (down) {
            output.keyDown(hidUsage);
        } else {
            output.keyUp(hidUsage);
        }
        if (!output.isOpen()) {
            return false;
        }
        if (!pacer.pause(TEXT_REPORT_INTERVAL_MS)) {
            output.releaseAllKeys();
            return false;
        }
        return true;
    }

    /** Capture de diagnostic des octets vidéo déchiffrés (tests en direct uniquement). */
    static volatile java.io.OutputStream debugTap;

    public Ilo3Console() {
    }


    @Override
    public ConsoleSession open(IloSessionContext ctx, FrameSink sink, ConsoleMode mode) throws IOException {
        if (mode == ConsoleMode.SHARE) {
            throw new IOException("Le partage de console n'est pas pris en charge par l'iLO 3");
        }
        WebSession web = ctx.newWebSession();
        Session s = null;
        try {
            Ilo3RcInfo rc = Ilo3RcInfo.fetch(web);
            String key = web.sessionKey();
            if (key == null || key.isEmpty()) {
                throw new IOException(Messages.t("kvm.ilo3.session_key_missing"));
            }
            s = new Session(ctx, web, rc, key.getBytes(StandardCharsets.ISO_8859_1), sink);
            s.start(mode);
            return s;
        } catch (IOException | RuntimeException e) {
            if (s != null) {
                s.abort();
            } else {
                web.close();
            }
            throw e;
        }
    }

    // --- protocole ------------------------------------------------------------------------------------------

    static final int MARKER = 0x50;
    static final int CMD_KVM = 0x2001;
    static final int CMD_COMMAND = 0x2002;
    static final int CMD_SEIZE = 0x0055;

    /** Requête de connexion de 34 octets. */
    static byte[] hello(int command, byte[] sessionKey, Ilo3RcInfo rc) throws IOException {
        if (sessionKey.length > 32) {
            throw new IOException(Messages.t("kvm.ilo3.session_key_long"));
        }
        byte[] field = new byte[32];
        System.arraycopy(sessionKey, 0, field, 0, sessionKey.length);
        int cmd = command;
        if (rc.hasFeature("ENCRYPT_KEY")) {
            byte[] mask = rc.encKeyText.getBytes(StandardCharsets.ISO_8859_1);
            for (int i = 0; i < sessionKey.length; i++) {
                field[i] ^= mask[i % mask.length];
            }
            cmd |= rc.hasFeature("ENCRYPT_VMKEY") ? 0x4000 : 0x8000;
        }
        byte[] out = new byte[34];
        out[0] = (byte) cmd;
        out[1] = (byte) (cmd >> 8);
        System.arraycopy(field, 0, out, 2, 32);
        return out;
    }

    /**
     * Enregistrement clavier de 10 octets de l'applet : {@code 01 00 modificateurs 00 k1..k6} (usages HID ;
     * les usages 0xE0 à 0xE7 alimentent l'octet des modificateurs, au plus six touches).
     */
    static byte[] keyRecord(Iterable<Integer> pressed) {
        byte[] r = new byte[10];
        r[0] = 1;
        int mods = 0;
        int n = 0;
        for (int u : pressed) {
            if (u >= 0xE0 && u <= 0xE7) {
                mods |= 1 << (u - 0xE0);
            } else if (n < 6) {
                r[4 + n++] = (byte) u;
            }
        }
        r[2] = (byte) mods;
        return r;
    }

    /**
     * Enregistrement souris de 10 octets de l'applet : {@code 02 00 x16 y16 dx dy boutons 00}, avec la position
     * absolue en 0..3000 et le déplacement relatif borné à ±127. Comme dans l'applet ({@code cim.sendMouse},
     * {@code dy = ancienY - nouveauY}) l'axe Y du déplacement est inversé par rapport à l'écran : {@code screenDy}
     * positif (vers le bas) devient un octet négatif.
     */
    static byte[] mouseRecord(int absX, int absY, int screenDx, int screenDy, int buttons) {
        byte[] r = new byte[10];
        r[0] = 2;
        r[2] = (byte) absX;
        r[3] = (byte) (absX >> 8);
        r[4] = (byte) absY;
        r[5] = (byte) (absY >> 8);
        r[6] = (byte) Math.max(-127, Math.min(127, screenDx));
        r[7] = (byte) Math.max(-127, Math.min(127, -screenDy));
        r[8] = (byte) buttons;
        return r;
    }

    /** Une session console ouverte : deux sockets, deux threads de lecture, une session web. */
    static final class Session implements ConsoleSession, Ilo3VideoDecoder.Events, TextOutput {
        private final IloSessionContext ctx;
        private final WebSession web;
        private final Ilo3RcInfo rc;
        private final byte[] sessionKey;
        private final FrameSink sink;

        private Socket kvm;
        private Socket cmd;
        private OutputStream kvmOut;
        private OutputStream cmdOut;
        private final Object kvmWriteLock = new Object();
        private final Object cmdWriteLock = new Object();
        private final Ilo3Crypto.Direction tx;
        private final Ilo3Crypto.Direction rx;
        private Ilo3VideoDecoder decoder;

        private volatile boolean open;
        private boolean closeNotified;
        private boolean closed;

        // état des entrées
        private final List<Integer> pressed = new ArrayList<>();
        private int buttons;
        private int pointerX;
        private int pointerY;

        Session(IloSessionContext ctx, WebSession web, Ilo3RcInfo rc, byte[] sessionKey, FrameSink sink) {
            this.ctx = ctx;
            this.web = web;
            this.rc = rc;
            this.sessionKey = sessionKey;
            this.sink = sink;
            this.tx = new Ilo3Crypto.Direction(rc.encKey);
            this.rx = new Ilo3Crypto.Direction(rc.encKey);
            this.decoder = new Ilo3VideoDecoder(this, rx);
            this.decoder.setTap(debugTap);
        }

        void start(ConsoleMode mode) throws IOException {
            kvm = ctx.openTcp(rc.rcPort, TIMEOUT_MS);
            kvm.setTcpNoDelay(true);
            kvm.setSoTimeout(TIMEOUT_MS);
            InputStream in = kvm.getInputStream();
            kvmOut = kvm.getOutputStream();
            int marker = in.read();
            if (marker != MARKER) {
                throw new IOException("Octet d'accueil console inattendu : " + marker);
            }
            kvmOut.write(hello(CMD_KVM, sessionKey, rc));
            kvmOut.flush();
            int r = in.read();
            if (r == 'S' || r == 'Y') {
                if (mode != ConsoleMode.SEIZE) {
                    throw new ConsoleBusyException(Messages.t("kvm.ilo3.busy"), false);
                }
                kvmOut.write(new byte[] {(byte) CMD_SEIZE, (byte) (CMD_SEIZE >> 8)});
                kvmOut.flush();
                r = in.read();
                if (r != 'R') {
                    throw new IOException(Messages.t("kvm.ilo3.seize_refused"));
                }
            } else if (r != 'R' && r != 'W') {
                throw failure(r);
            }
            open = true;
            Thread kt = new Thread(() -> readKvm(in), "ilo3-kvm");
            kt.setDaemon(true);
            kt.start();
            sink.onConnected();
            if (r == 'W') {
                sink.onStatus("license", Messages.t("kvm.ilo3.unlicensed"));
            }
            try {
                openCommandChannel();
            } catch (IOException e) {
                sink.onStatus("command", "Canal de commandes indisponible : " + e.getMessage());
            }
        }

        private static IOException failure(int r) {
            switch (r) {
                case 'Q':
                    return new IOException(Messages.t("kvm.ilo3.access_refused"));
                case 'X':
                    return new IOException("Aucune session de console libre sur l'iLO");
                case -1:
                    return new IOException(Messages.t("kvm.closed_by_ilo"));
                default:
                    return new IOException(Messages.t("kvm.ilo3.unexpected_reply", Integer.toHexString(r)));
            }
        }

        private void openCommandChannel() throws IOException {
            Socket c = ctx.openTcp(rc.rcPort, TIMEOUT_MS);
            try {
                c.setTcpNoDelay(true);
                c.setSoTimeout(TIMEOUT_MS);
                InputStream in = c.getInputStream();
                OutputStream out = c.getOutputStream();
                int marker = -1;
                for (int i = 0; i < 30; i++) {
                    marker = in.read();
                    if (marker == MARKER || marker < 0) {
                        break;
                    }
                }
                if (marker != MARKER) {
                    throw new IOException("marqueur du canal de commandes absent");
                }
                out.write(hello(CMD_COMMAND, sessionKey, rc));
                out.flush();
                int r = in.read();
                if (r != 'R' && r != 'W') {
                    throw failure(r);
                }
                cmd = c;
                cmdOut = out;
            } catch (IOException | RuntimeException e) {
                try {
                    c.close();
                } catch (IOException ignored) {
                    // la cause d'origine prime
                }
                throw e;
            }
            Thread t = new Thread(() -> readCommands(cmd), "ilo3-cmd");
            t.setDaemon(true);
            t.start();
        }

        // --- threads de lecture ---------------------------------------------------------------------------

        private void readKvm(InputStream in) {
            byte[] buf = new byte[32 * 1024];
            String reason = null;
            try {
                while (open) {
                    int n;
                    try {
                        n = in.read(buf);
                    } catch (SocketTimeoutException e) {
                        continue;
                    }
                    if (n < 0) {
                        reason = Messages.t("kvm.ilo3.console_closed");
                        break;
                    }
                    decoder.feed(buf, 0, n);
                }
            } catch (IOException | RuntimeException e) {
                if (open) {
                    reason = "Console interrompue : " + e.getMessage();
                }
            }
            if (open) {
                finish(reason);
            }
        }

        private void readCommands(Socket c) {
            String reason = null;
            try {
                InputStream in = c.getInputStream();
                byte[] h = new byte[12];
                while (open) {
                    if (!readFully(in, h, 12)) {
                        continue;
                    }
                    int cmdId = h[0] & 0xFF;
                    int perm = h[10] & 0xFF;
                    switch (cmdId) {
                        case 2:
                            sink.onStatus("post", Messages.t("kvm.ilo3.post_done"));
                            break;
                        case 3: {
                            int v = readByte(in);
                            sink.onStatus("power", v == 0 ? "off" : "on");
                            break;
                        }
                        case 4: {
                            int v = readByte(in);
                            sink.onStatus("health", v == 0 ? "ok" : v == 1 ? "degraded" : v == 2 ? "critical" : "off");
                            break;
                        }
                        case 5: {
                            byte[] p = new byte[2];
                            readFully(in, p, 2);
                            sink.onStatus("post", String.format("%02X%02X", p[1] & 0xFF, p[0] & 0xFF));
                            break;
                        }
                        case 6: {
                            skip(in, 128);
                            // un autre client demande la main : l'applet officielle l'accepte sur confirmation
                            // de l'utilisateur ; sans interface ici, on cède la console.
                            sendCommandBool(true);
                            sink.onSeized();
                            reason = "Un autre client a pris la main sur la console";
                            open = false;
                            break;
                        }
                        case 7:
                            skip(in, 4);
                            break;
                        case 9:
                            skip(in, 128);
                            sendCommandBool(false);
                            sink.onStatus("share", Messages.t("kvm.ilo3.share_refused"));
                            break;
                        case 10:
                            reason = Messages.t("kvm.ilo3.firmware_update");
                            open = false;
                            break;
                        case 11:
                            if (perm == 2) {
                                reason = Messages.t("kvm.ilo3.permission_removed");
                                open = false;
                            }
                            break;
                        case 13:
                            skip(in, 1);
                            break;
                        case 14:
                            reason = Messages.t("kvm.ilo3.unlicensed");
                            open = false;
                            break;
                        case 15:
                            reason = Messages.t("kvm.ilo3.resetting");
                            open = false;
                            break;
                        default:
                            break;
                    }
                    if (!open) {
                        break;
                    }
                }
            } catch (IOException | RuntimeException e) {
                // le canal de commandes est secondaire : la console vidéo continue sans lui
                if (open) {
                    sink.onStatus("command", Messages.t("kvm.ilo3.command_channel_closed"));
                }
                return;
            }
            if (reason != null) {
                finish(reason);
            }
        }

        private static boolean readFully(InputStream in, byte[] b, int n) throws IOException {
            int off = 0;
            while (off < n) {
                int r;
                try {
                    r = in.read(b, off, n - off);
                } catch (SocketTimeoutException e) {
                    if (off == 0) {
                        return false;
                    }
                    continue;
                }
                if (r < 0) {
                    throw new IOException("canal fermé");
                }
                off += r;
            }
            return true;
        }

        private static int readByte(InputStream in) throws IOException {
            byte[] b = new byte[1];
            while (!readFully(in, b, 1)) {
                // attend l'octet
            }
            return b[0] & 0xFF;
        }

        private static void skip(InputStream in, int n) throws IOException {
            byte[] b = new byte[n];
            while (!readFully(in, b, n)) {
                // attend la charge utile
            }
        }

        private void sendCommandBool(boolean v) {
            synchronized (cmdWriteLock) {
                try {
                    cmdOut.write(new byte[] {(byte) (v ? 4 : 3), 0, 0, 0});
                    cmdOut.flush();
                } catch (IOException ignored) {
                    // la fermeture suit
                }
            }
        }

        // --- événements du décodeur ---------------------------------------------------------------------

        @Override
        public void onResize(int width, int height) {
            sink.onResize(width, height);
        }

        @Override
        public void onNoVideo() {
            sink.onStatus("video", Messages.t("kvm.no_video"));
        }

        @Override
        public void onBlock(int x, int y, int w, int h, int[] argb) {
            sink.onBlock(x, y, w, h, argb);
        }

        @Override
        public void onClear() {
            sink.onResize(decoder.screenWidth(), decoder.screenHeight());
        }

        @Override
        public void onAckRequested() {
            sendKvm(new byte[] {0x0c, 0});
        }

        @Override
        public void onRefreshRequested() {
            sendKvm(new byte[] {5, 0});
        }

        @Override
        public void onCipher(int mode) {
            sink.onStatus("encryption", mode == 0 ? "aucun" : mode == 1 ? "RC4 128 bits" : "AES 128 bits");
        }

        @Override
        public void onHeader(int bitsPerColor, int cipher, int licenseBits, int flags) {
        }

        @Override
        public void onPower(boolean on) {
            sink.onStatus("power", on ? "on" : "off");
        }

        @Override
        public void onFrameRate(int fps) {
            sink.onStatus("fps", Integer.toString(fps));
        }

        @Override
        public void onPrint(int channel, String text) {
            if (channel == 1 || channel == 2) {
                sink.onStatus("firmware" + channel, text);
            } else if (channel == 4) {
                sink.onStatus("message", text);
            }
        }

        @Override
        public void onSeize() {
            sink.onSeized();
        }

        @Override
        public void onExit() {
            // le décodeur passe en état « verrouillé » et demande un rafraîchissement
        }

        // --- émission ----------------------------------------------------------------------------------------

        /** Envoie un enregistrement sur le canal KVM, masqué si le flux est chiffré (même masque que la vidéo). */
        void sendKvm(byte[] rec) {
            if (!open) {
                return;
            }
            synchronized (kvmWriteLock) {
                try {
                    byte[] out = rec.clone();
                    int mode = decoder.activeCipher();
                    if (mode != Ilo3Crypto.NONE) {
                        for (int i = 0; i < out.length; i++) {
                            out[i] ^= (byte) tx.next(mode);
                        }
                    }
                    kvmOut.write(out);
                    kvmOut.flush();
                } catch (IOException e) {
                    finish("Écriture console impossible : " + e.getMessage());
                }
            }
        }

        private void sendKeys() {
            synchronized (pressed) {
                sendKvm(keyRecord(pressed));
            }
        }

        @Override
        public void keyDown(int hidUsage) {
            synchronized (pressed) {
                if (hidUsage <= 0 || hidUsage > 0xE7 || pressed.contains(hidUsage)) {
                    return;
                }
                pressed.add(hidUsage);
            }
            sendKeys();
        }

        @Override
        public void keyUp(int hidUsage) {
            synchronized (pressed) {
                if (!pressed.remove(Integer.valueOf(hidUsage))) {
                    return;
                }
            }
            sendKeys();
        }

        @Override
        public void releaseAllKeys() {
            synchronized (pressed) {
                pressed.clear();
            }
            sendKeys();
        }

        @Override
        public void typeText(String text) {
            sendText(text, this, Session::sleep);
        }

        @Override
        public void ctrlAltDel() {
            sendKvm(new byte[] {1, 0, 5, 0, 76, 0, 0, 0, 0, 0});
            sleep(250);
            sendKvm(new byte[] {1, 0, 5, 0, 0, 0, 0, 0, 0, 0});
            sleep(5);
            releaseAllKeys();
        }

        private static boolean sleep(long ms) {
            try {
                Thread.sleep(ms);
                return true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        @Override
        public void mouseMove(int dx, int dy) {
            sendMouse(dx, dy);
        }

        @Override
        public void mouseButton(int button, boolean down) {
            int bit = button == 1 ? 1 : button == 2 ? 2 : button == 3 ? 4 : 0;
            if (bit == 0) {
                return;
            }
            synchronized (this) {
                buttons = down ? (buttons | bit) : (buttons & ~bit);
            }
            sendMouse(0, 0);
        }

        /** Enregistrement souris : position absolue (0 à 3000) et déplacement relatif (Y inversé), comme l'applet. */
        private void sendMouse(int dx, int dy) {
            byte[] r;
            synchronized (this) {
                int w = Math.max(1, decoder.screenWidth());
                int h = Math.max(1, decoder.screenHeight());
                pointerX = Math.max(0, Math.min(w, pointerX + dx));
                pointerY = Math.max(0, Math.min(h, pointerY + dy));
                r = mouseRecord(3000 * pointerX / w, 3000 * pointerY / h, dx, dy, buttons);
            }
            sendKvm(r);
        }

        @Override
        public void refresh() {
            sendKvm(new byte[] {5, 0});
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        // --- fermeture ----------------------------------------------------------------------------------------

        private void finish(String reason) {
            boolean notify;
            synchronized (this) {
                notify = !closeNotified;
                closeNotified = true;
            }
            open = false;
            closeSockets();
            web.close();
            if (notify) {
                sink.onClosed(reason);
            }
        }

        void abort() {
            open = false;
            closeSockets();
            web.close();
        }

        private void closeSockets() {
            synchronized (this) {
                if (closed) {
                    return;
                }
                closed = true;
            }
            for (Socket s : new Socket[] {kvm, cmd}) {
                if (s != null) {
                    try {
                        s.close();
                    } catch (IOException ignored) {
                        // fermeture best effort
                    }
                }
            }
        }

        @Override
        public void close() {
            if (open) {
                try {
                    releaseAllKeys();
                } catch (RuntimeException ignored) {
                    // la socket peut déjà être fermée
                }
            }
            finish(null);
        }
    }
}
