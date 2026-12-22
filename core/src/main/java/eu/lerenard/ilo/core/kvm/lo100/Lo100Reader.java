package eu.lerenard.ilo.core.kvm.lo100;

import eu.lerenard.ilo.core.kvm.FrameSink;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;

/**
 * Lecteur du flux BMC → client du protocole Mahogany. Chaque appel de {@link #readMessage()} lit un message
 * complet : la vidéo est décodée dans un {@link Lo100Screen} (si un {@link FrameSink} est fourni, sinon les
 * messages vidéo sont lus et ignorés), la poignée de main est acquittée automatiquement
 * ({@code ServerHandshake} → {@code ClientHandshake}) et le reste est remonté au {@link Handler}. Les formats
 * sont ceux des classes {@code mahoganyprotocol} de l'applet ; voir {@code docs/protocol-lo100.md}.
 */
public final class Lo100Reader {
    /** Identifiants des messages serveur → client. */
    public static final int MSG_STORAGE_STATUS = 137;
    public static final int MSG_MULTI_USER_STATE = 197;
    public static final int MSG_SERVER_DISCONNECT = 198;
    public static final int MSG_SERVER_HANDSHAKE = 200;
    public static final int MSG_FIRMWARE_VERSION = 201;
    public static final int MSG_INFORM_KEY_INDICATORS = 213;
    public static final int MSG_INFORM_VESA_MODE = 225;
    public static final int MSG_BIT_BLT = 226;
    public static final int MSG_ENHANCE_BIT_BLT = 227;
    public static final int MSG_STANDBY_POWER = 228;
    public static final int MSG_SET_PALETTE = 230;
    public static final int MSG_SET_TEXT_CURSOR = 234;
    public static final int MSG_SPECIAL_GRAPHICS_BIT = 235;
    public static final int MSG_MATROX_GRAPHICS_CURSOR = 236;
    public static final int MSG_GRAPHICS_REGISTER_VALUE = 238;

    /** État multi-utilisateur ({@code MultiUserState}, deux sessions au plus). */
    public static final class MultiUser {
        public static final int FULL_CONTROL = 0;
        public static final int VIEW_ONLY = 1;
        public static final int EPHEMERAL = 2;
        public static final int FORCIBLE_DISCONNECT = 3;
        public static final int USER_VALID = 0x01;
        public static final int USER_FULL_CONTROL = 0x02;
        public static final int USER_IDENTITY = 0x80;

        public final int flags;
        public final String[] names;
        public final int[] userFlags;

        MultiUser(int flags, String[] names, int[] userFlags) {
            this.flags = flags;
            this.names = names;
            this.userFlags = userFlags;
        }

        /** 0 contrôle total, 1 lecture seule, 2 connexion éphémère, 3 déconnexion forcée. */
        public int status() {
            return (flags & 0x18) >> 3;
        }

        public boolean canTakeFullControl() {
            return (flags & 0x01) != 0;
        }

        public boolean canDisconnectOthers() {
            return (flags & 0x02) != 0;
        }

        public boolean canDoStorage() {
            return (flags & 0x100) != 0;
        }

        public boolean canWriteStorage() {
            return (flags & 0x200) != 0;
        }

        public boolean dvdRomAllowed() {
            return (flags & 0x400) != 0;
        }

        public boolean remoteStorageAllowed() {
            return (flags & 0x2000) != 0;
        }

        /** Vrai si une autre session valide détient le contrôle total. */
        public boolean otherHasControl() {
            for (int i = 0; i < userFlags.length; i++) {
                int f = userFlags[i];
                if ((f & USER_VALID) != 0 && (f & USER_IDENTITY) == 0 && (f & USER_FULL_CONTROL) != 0) {
                    return true;
                }
            }
            return false;
        }

        /** Nom de l'autre session valide, ou null. */
        public String otherUser() {
            for (int i = 0; i < userFlags.length; i++) {
                int f = userFlags[i];
                if ((f & USER_VALID) != 0 && (f & USER_IDENTITY) == 0) {
                    return names[i];
                }
            }
            return null;
        }
    }

    /** {@code StorageStatus} : état des deux partages de média virtuel annoncé par le BMC. */
    public static final class StorageStatus {
        public static final int STATUS_CONNECTED = 0;
        public static final int STATUS_DISCONNECTED_BY_REQUEST = 1;
        public static final int STATUS_CONNECT_FAILED = 2;
        public static final int STATUS_DISCONNECT_ERROR = 3;
        public static final int STATUS_NOT_CONNECTED = 4;

        public final byte[] ipAddress;
        public final int shareIndex0;
        public final int shareIndex1;
        public final int port;
        public final int shareType0;
        public final int shareType1;
        public final int status0;
        public final int status1;
        public final int ipType;
        public final String path0;
        public final String path1;

        StorageStatus(byte[] ip, int i0, int i1, int port, int t0, int t1, int s0, int s1, int ipType, String p0,
                String p1) {
            this.ipAddress = ip;
            this.shareIndex0 = i0;
            this.shareIndex1 = i1;
            this.port = port;
            this.shareType0 = t0;
            this.shareType1 = t1;
            this.status0 = s0;
            this.status1 = s1;
            this.ipType = ipType;
            this.path0 = p0;
            this.path1 = p1;
        }
    }

    /** Messages non vidéo ; appelé depuis le thread de lecture. */
    public interface Handler {
        /** Droits annoncés par le BMC dans la poignée de main : {@code k} clavier, {@code v} vidéo, {@code m} souris, {@code s} stockage. */
        default void onPrivileges(boolean keyboard, boolean video, boolean mouse, boolean storage) {
        }

        default void onFirmwareVersion(String version) {
        }

        default void onMultiUserState(MultiUser state) {
        }

        default void onServerDisconnect(int reason, String message) {
        }

        default void onKeyIndicators(boolean caps, boolean num, boolean scroll) {
        }

        default void onStorageStatus(StorageStatus status) {
        }

        /** Le BMC signale que l'hôte est en veille (aucun signal vidéo) ; la vidéo repasse à zéro. */
        default void onStandbyPower() {
        }

        /** Nouveau mode vidéo annoncé (après redimensionnement de l'écran). */
        default void onVideoMode(int width, int height) {
        }
    }

    private static final boolean DEBUG = Boolean.getBoolean("lo100.debug");

    private final Lo100Link link;
    private final Lo100In in;
    private final Lo100Screen screen;
    private final Handler handler;

    /**
     * @param sink destinataire de la vidéo, ou null pour ignorer la vidéo
     * @param alive faux interrompt l'attente d'un message (fermeture)
     */
    public Lo100Reader(Lo100Link link, FrameSink sink, Handler handler, BooleanSupplier alive) throws IOException {
        this(link, link.in(), sink, handler, alive);
    }

    Lo100Reader(Lo100Link link, InputStream stream, FrameSink sink, Handler handler, BooleanSupplier alive) {
        this.link = link;
        this.in = new Lo100In(stream, alive);
        this.screen = sink == null ? null : new Lo100Screen(sink);
        this.handler = handler;
    }

    /** L'écran décodé (clignotement du texte, taille). Null sans {@link FrameSink}. */
    Lo100Screen screen() {
        return screen;
    }

    /**
     * Lit et traite un message. Renvoie faux si le flux s'est terminé proprement entre deux messages.
     *
     * @throws IOException flux interrompu, message inconnu ou charge utile invraisemblable
     */
    public boolean readMessage() throws IOException {
        int cmd = in.firstByte();
        if (cmd < 0) {
            return false;
        }
        if (DEBUG) {
            System.err.println("lo100: <- message " + cmd);
        }
        switch (cmd) {
            case MSG_SERVER_HANDSHAKE:
                byte[] hello = in.bytes(32);
                handler.onPrivileges(privilege(hello, 'k'), privilege(hello, 'v'), privilege(hello, 'm'),
                        privilege(hello, 's'));
                if (link != null) {
                    link.send(link.handshake());
                }
                break;
            case MSG_FIRMWARE_VERSION: {
                int n = in.i32();
                handler.onFirmwareVersion(in.string(n).trim());
                break;
            }
            case MSG_MULTI_USER_STATE: {
                int flags = in.i32();
                int n0 = in.u8();
                int n1 = in.u8();
                int f0 = in.u8();
                int f1 = in.u8();
                String a = in.string(n0);
                String b = in.string(n1);
                handler.onMultiUserState(new MultiUser(flags, new String[] {a, b}, new int[] {f0, f1}));
                break;
            }
            case MSG_SERVER_DISCONNECT: {
                int reason = in.i32();
                int n = in.u16();
                handler.onServerDisconnect(reason, in.string(n));
                break;
            }
            case MSG_INFORM_KEY_INDICATORS: {
                int c = in.u8();
                int nl = in.u8();
                int s = in.u8();
                handler.onKeyIndicators(c != 0, nl != 0, s != 0);
                break;
            }
            case MSG_STORAGE_STATUS:
                handler.onStorageStatus(readStorageStatus());
                break;
            case MSG_STANDBY_POWER:
                in.skip(15);
                if (screen != null) {
                    screen.standbyPower();
                    if (link != null) {
                        link.send(Lo100Wire.invalidate(0, 0, screen.invalidateWidth(), screen.invalidateHeight()));
                    }
                }
                handler.onStandbyPower();
                break;
            case MSG_INFORM_VESA_MODE: {
                int mode = in.u16();
                int w = in.u16();
                int h = in.u16();
                int bpp = in.u16();
                if (screen != null) {
                    screen.informVesaMode(mode, w, h, bpp);
                    if (link != null) {
                        link.send(Lo100Wire.invalidate(0, 0, screen.invalidateWidth(), screen.invalidateHeight()));
                    }
                    handler.onVideoMode(screen.width(), screen.height());
                }
                break;
            }
            case MSG_BIT_BLT: {
                int type = in.u16();
                int fh = in.u8();
                int fw = in.u8();
                in.skip(8);
                int x = in.u16();
                int y = in.u16();
                int w = in.u16();
                int h = in.u16();
                int size = in.i32();
                byte[] data = in.bytes(size);
                if (screen != null) {
                    screen.bitBlt(type, fh, fw, x, y, w, h, data, size);
                }
                break;
            }
            case MSG_ENHANCE_BIT_BLT: {
                int type = in.u16();
                int tw = in.u8();
                int th = in.u8();
                int trip = in.i32();
                int rep = in.i32();
                in.i32();
                int size = in.i32();
                int[] low = new int[64];
                int[] high = new int[64];
                for (int i = 0; i < 64; i++) {
                    low[i] = in.i32();
                    high[i] = in.i32();
                }
                byte[] data = in.bytes(size);
                if (screen != null) {
                    screen.enhanceBitBlt(type, tw, th, trip, rep, low, high, data, size);
                }
                break;
            }
            case MSG_SET_PALETTE: {
                int na = in.u16();
                byte[] attr = in.bytes(na * 2);
                int np = in.u16();
                byte[] pal = in.bytes(np * 4);
                if (screen != null) {
                    screen.setPalette(attr, na, pal, np);
                }
                break;
            }
            case MSG_SET_TEXT_CURSOR: {
                int x = in.u8();
                int y = in.u8();
                int start = in.u8();
                int stop = in.u8();
                if (screen != null) {
                    screen.setTextCursor(x, y, start, stop);
                }
                break;
            }
            case MSG_SPECIAL_GRAPHICS_BIT: {
                int v = in.i32();
                if (screen != null) {
                    screen.setSpecialGraphicsBit(v);
                }
                break;
            }
            case MSG_MATROX_GRAPHICS_CURSOR:
                in.skip(256 + 64 * 48);
                break;
            case MSG_GRAPHICS_REGISTER_VALUE:
                in.skip(17 * 4);
                break;
            default:
                throw new IOException("Message LO100 inconnu : " + cmd);
        }
        return true;
    }

    /** Comme l'applet : la partie après le premier espace du texte de poignée de main, en minuscules. */
    static boolean privilege(byte[] hello, char flag) {
        StringBuilder text = new StringBuilder(hello.length);
        for (byte b : hello) {
            char c = (char) (b & 0xFF);
            text.append(Character.isJavaIdentifierPart(c) ? c : ' ');
        }
        String data = text.toString().trim();
        int space = data.indexOf(' ');
        return space >= 0 && data.substring(space + 1).trim().toLowerCase(java.util.Locale.ROOT).indexOf(flag) >= 0;
    }

    private StorageStatus readStorageStatus() throws IOException {
        byte[] ip = in.bytes(16);
        int i0 = (byte) in.u8();
        int i1 = (byte) in.u8();
        int port = in.u16();
        int l0 = in.u8();
        int l1 = in.u8();
        int t0 = (byte) in.u8();
        int t1 = (byte) in.u8();
        int s0 = (byte) in.u8();
        int s1 = (byte) in.u8();
        int ipType = in.u8();
        in.skip(5);
        byte[] p0 = in.bytes(512);
        byte[] p1 = in.bytes(512);
        return new StorageStatus(ip, i0, i1, port, t0, t1, s0, s1, ipType,
                new String(p0, 0, Math.min(512, l0 << 1), StandardCharsets.UTF_16LE),
                new String(p1, 0, Math.min(512, l1 << 1), StandardCharsets.UTF_16LE));
    }
}
