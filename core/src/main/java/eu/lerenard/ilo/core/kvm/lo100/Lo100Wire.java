package eu.lerenard.ilo.core.kvm.lo100;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Messages client → BMC du protocole Mahogany (LO100), petit-boutistes, un octet de commande puis la charge utile.
 * Identifiants et formats relevés dans l'applet {@code M2.JAR} ({@code MessageSender}, paquet
 * {@code mahoganyprotocol}). Aucun message de contrôle d'alimentation n'existe ici : la commande {@code 228}
 * ({@code StandbyPower}) n'est qu'une notification serveur → client.
 */
public final class Lo100Wire {
    public static final int CMD_CLIENT_HANDSHAKE = 221;
    public static final int CMD_REQUEST_VESA_MODE = 241;
    public static final int CMD_INVALIDATE = 242;
    public static final int CMD_INFORM_HLEVEL_COMPRESSION = 243;
    public static final int CMD_CLIENT_ABSOLUTE_MODE = 177;
    public static final int CMD_CLIENT_RELATIVE_MODE = 178;
    public static final int CMD_BUTTON_STATE_ABSOLUTE = 179;
    public static final int CMD_BUTTON_STATE_RELATIVE = 180;
    public static final int CMD_MOUSE_MOVE = 181;
    public static final int CMD_REQUEST_KEY_INDICATORS = 193;
    public static final int CMD_KEY_STATE_CHANGE = 209;
    public static final int CMD_CLIENT_NOP = 210;
    public static final int CMD_REQUEST_PRIMARY_CONTROL = 211;
    public static final int CMD_DISCONNECT_USER = 214;
    public static final int CMD_RELINQUISH_FULL_CONTROL = 215;
    public static final int CMD_CLIENT_DISCONNECT = 216;
    public static final int CMD_STORAGE_CLIENT_CONNECT = 153;
    public static final int CMD_STORAGE_CLIENT_DISCONNECT = 154;

    /** Signature de la poignée de main d'une applet intégrée à la page web. */
    public static final int EMBEDDED_SIGNATURE = 0x5A5A5A5A;
    public static final int USER_FIELD = 16;
    public static final int PASSWORD_FIELD = 20;
    public static final int PASSWORD_FULL_FIELD = 128;
    /** Vidéo | souris | clavier | stockage 0 | stockage 1. */
    public static final int CONFIG_EVERYTHING = 31;
    /** Raison de déconnexion « Exit with success » de l'applet. */
    public static final int DISCONNECT_SUCCESS = 0;

    private Lo100Wire() {
    }

    private static ByteArrayOutputStream start(int cmd) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(32);
        o.write(cmd);
        return o;
    }

    private static void le16(ByteArrayOutputStream o, int v) {
        o.write(v);
        o.write(v >> 8);
    }

    private static void le32(ByteArrayOutputStream o, int v) {
        o.write(v);
        o.write(v >> 8);
        o.write(v >> 16);
        o.write(v >> 24);
    }

    private static void padded(ByteArrayOutputStream o, String s, int width) {
        byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
        int n = Math.min(b.length, width);
        o.write(b, 0, n);
        for (int i = n; i < width; i++) {
            o.write(0);
        }
    }

    /** {@code ClientNOP} : première émission de l'applet après la connexion TCP (commande + 7 octets nuls). */
    public static byte[] nop() {
        return new byte[] {(byte) CMD_CLIENT_NOP, 0, 0, 0, 0, 0, 0, 0};
    }

    /**
     * {@code ClientHandshake} : signature, longueurs (nom 16, mot de passe 20, configuration 4, clé 0), nom
     * complété de zéros à 16, mot de passe (20 premiers caractères du jeton), configuration, clé vide, puis le
     * jeton complet complété de zéros à 128.
     */
    public static byte[] clientHandshake(String user, String token) {
        ByteArrayOutputStream o = start(CMD_CLIENT_HANDSHAKE);
        le32(o, EMBEDDED_SIGNATURE);
        le32(o, USER_FIELD);
        le32(o, PASSWORD_FIELD);
        le32(o, 4);
        le32(o, 0);
        padded(o, user, USER_FIELD);
        padded(o, token, PASSWORD_FIELD);
        le32(o, CONFIG_EVERYTHING);
        padded(o, token, PASSWORD_FULL_FIELD);
        return o.toByteArray();
    }

    public static byte[] requestKeyIndicators() {
        return new byte[] {(byte) CMD_REQUEST_KEY_INDICATORS, 0};
    }

    public static byte[] requestVesaMode() {
        return new byte[] {(byte) CMD_REQUEST_VESA_MODE, 0};
    }

    public static byte[] requestPrimaryControl() {
        return new byte[] {(byte) CMD_REQUEST_PRIMARY_CONTROL, 0};
    }

    public static byte[] relinquishFullControl() {
        return new byte[] {(byte) CMD_RELINQUISH_FULL_CONTROL, 0};
    }

    /** {@code Invalidate} d'un seul rectangle (en unités de l'écran : cellules en mode texte). */
    public static byte[] invalidate(int x, int y, int w, int h) {
        ByteArrayOutputStream o = start(CMD_INVALIDATE);
        le16(o, 1);
        le16(o, x);
        le16(o, y);
        le16(o, w);
        le16(o, h);
        return o.toByteArray();
    }

    public static byte[] clientDisconnect(int reason, String message) {
        ByteArrayOutputStream o = start(CMD_CLIENT_DISCONNECT);
        le32(o, reason);
        byte[] m = message.getBytes(StandardCharsets.ISO_8859_1);
        le32(o, m.length);
        o.write(m, 0, m.length);
        return o.toByteArray();
    }

    /** {@code KeyStateChange} : usage HID clavier (page 0x07), appui/relâchement, non pré-traduit. */
    public static byte[] keyStateChange(int hidUsage, boolean down) {
        return new byte[] {(byte) CMD_KEY_STATE_CHANGE, (byte) hidUsage, (byte) (hidUsage >>> 8),
                (byte) (down ? 1 : 0), 0};
    }

    public static byte[] clientAbsoluteMode(boolean absolute) {
        return new byte[] {(byte) CMD_CLIENT_ABSOLUTE_MODE, (byte) (absolute ? 1 : 0)};
    }

    /** {@code ClientRelativeMode} : bit 0 = relatif, bit 4 = curseur masqué. */
    public static byte[] clientRelativeMode(boolean relative, boolean hideCursor) {
        return new byte[] {(byte) CMD_CLIENT_RELATIVE_MODE, (byte) ((relative ? 1 : 0) | (hideCursor ? 0x10 : 0))};
    }

    /** {@code MouseMove} : position ou déplacement en pixels selon le mode choisi, x à droite et y en bas. */
    public static byte[] mouseMove(int x, int y) {
        return new byte[] {(byte) CMD_MOUSE_MOVE,
                (byte) x, (byte) (x >>> 8), (byte) (x >>> 16), (byte) (x >>> 24),
                (byte) y, (byte) (y >>> 8), (byte) (y >>> 16), (byte) (y >>> 24)};
    }

    /** Octet d'état d'un bouton : position de molette centrée (0x80) et bit 0 = appuyé. */
    public static int buttonByte(boolean pressed) {
        return 0x80 | (pressed ? 1 : 0);
    }

    /** {@code ButtonStateAtRelative} : déplacement + états des 3 boutons (gauche, droit, milieu). */
    public static byte[] buttonStateRelative(int dx, int dy, boolean left, boolean right, boolean middle) {
        return buttons(CMD_BUTTON_STATE_RELATIVE, dx, dy, left, right, middle);
    }

    /** {@code ButtonStateAtAbsolute} : position absolue + états des 3 boutons ; (0, 0) sert à synchroniser la souris. */
    public static byte[] buttonStateAbsolute(int x, int y, boolean left, boolean right, boolean middle) {
        return buttons(CMD_BUTTON_STATE_ABSOLUTE, x, y, left, right, middle);
    }

    private static byte[] buttons(int cmd, int x, int y, boolean left, boolean right, boolean middle) {
        ByteArrayOutputStream o = start(cmd);
        le32(o, x);
        le32(o, y);
        o.write(3);
        o.write(buttonByte(left));
        o.write(buttonByte(right));
        o.write(buttonByte(middle));
        return o.toByteArray();
    }
}
