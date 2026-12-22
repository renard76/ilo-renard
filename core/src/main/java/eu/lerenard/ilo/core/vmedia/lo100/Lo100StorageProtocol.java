package eu.lerenard.ilo.core.vmedia.lo100;

import eu.lerenard.ilo.core.i18n.Messages;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Formats du média virtuel du LO100 (applet {@code MahoganyViewer}, voir {@code docs/protocol-lo100-media.md}).
 *
 * <p>Deux flux distincts : sur la connexion Mahogany de la console, le client émet {@code StorageClientConnect}
 * (153) et {@code StorageClientDisconnect} (154) et le BMC répond par {@code StorageStatus} (137) ; puis le BMC se
 * connecte lui-même au client (adresse et port annoncés dans le message 153) et lui adresse des commandes SCSI :
 * cette connexion est servie par {@link Lo100StorageServer}. Les formats de la seconde partie viennent du
 * désassemblage de {@code LIBM2-64.SO} (classe {@code StorageServerConnection}) ; tous les champs sont
 * petit-boutistes.
 */
public final class Lo100StorageProtocol {
    public static final int CMD_STORAGE_CLIENT_CONNECT = 153;
    public static final int CMD_STORAGE_CLIENT_DISCONNECT = 154;

    /** Index de partage « non défini » ({@code -1} dans l'applet). */
    public static final int SHARE_UNDEFINED = 0xFF;
    /** Type de média {@code DeviceType.DT_CD_ISO_IMAGE}. */
    public static final int TYPE_CD_ISO_IMAGE = 11;
    /** Type de média {@code DeviceType.DT_DVD_ISO_IMAGE}. */
    public static final int TYPE_DVD_ISO_IMAGE = 12;
    public static final int IP_TYPE_IPV4 = 1;
    /** Champ chemin du message 153 : 512 octets UTF-16LE, longueur (en caractères) sur un octet. */
    public static final int PATH_FIELD_BYTES = 512;
    public static final int MAX_PATH_CHARS = 255;

    /** Taille du message d'initialisation envoyé par le BMC à la connexion. */
    static final int SETUP_LENGTH = 544;
    /** Taille des en-têtes de paquet dans les deux sens. */
    static final int HEADER_LENGTH = 64;
    /** Taille maximale de la charge utile d'un paquet. */
    static final int CHUNK = 0x1000;
    /** Taille maximale d'une commande (CDB). */
    static final int MAX_CDB = 0x1000;
    /** Taille maximale d'un transfert hôte → périphérique (tampon du serveur natif). */
    static final int MAX_DATA_OUT = 0x30000;
    /** Type de partage {@code 0xFE} : demande d'énumération des périphériques locaux. */
    static final int SETUP_DISCOVERY = 0xFE;

    static final int PKT_DATA_IN = 2;
    static final int PKT_STATUS = 4;
    static final int FLAG_LAST = 1;
    /** Octet {@code 0x3f} de l'en-tête de commande : pas de phase de données sortantes. */
    static final int CMD_NO_DATA_OUT = 0x04 | 0x20;

    private Lo100StorageProtocol() {
    }

    /**
     * {@code StorageClientConnect} (153) pour un seul partage (index 0). Octet de commande, puis : adresse IP sur
     * 16 octets (IPv4 en queue), index de partage 0 et 1, port (u16), longueurs des chemins 0 et 1 (en caractères),
     * types 0 et 1, type d'adresse, 7 octets réservés, chemin 0 et chemin 1 (UTF-16LE, 512 octets chacun).
     */
    public static byte[] clientConnect(byte[] ipv4, int port, int shareType, String path) {
        if (ipv4 == null || ipv4.length != 4) {
            throw new IllegalArgumentException("adresse IPv4 attendue");
        }
        byte[] p = path.getBytes(StandardCharsets.UTF_16LE);
        if (path.length() > MAX_PATH_CHARS || p.length > PATH_FIELD_BYTES) {
            throw new IllegalArgumentException(Messages.t("media.lo100.path_long", String.valueOf(path.length())));
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream(1 + 32 + 2 * PATH_FIELD_BYTES);
        o.write(CMD_STORAGE_CLIENT_CONNECT);
        o.write(new byte[12], 0, 12);
        o.write(ipv4, 0, 4);
        o.write(0);
        o.write(SHARE_UNDEFINED);
        o.write(port);
        o.write(port >> 8);
        o.write(path.length());
        o.write(0);
        o.write(shareType);
        o.write(SHARE_UNDEFINED);
        o.write(IP_TYPE_IPV4);
        o.write(new byte[7], 0, 7);
        o.write(p, 0, p.length);
        o.write(new byte[PATH_FIELD_BYTES - p.length], 0, PATH_FIELD_BYTES - p.length);
        o.write(new byte[PATH_FIELD_BYTES], 0, PATH_FIELD_BYTES);
        return o.toByteArray();
    }

    /** {@code StorageClientDisconnect} (154) : octet de commande et un octet nul. */
    public static byte[] clientDisconnect() {
        return new byte[] {(byte) CMD_STORAGE_CLIENT_DISCONNECT, 0};
    }

    /** Premier message du BMC sur la connexion de stockage : partage demandé et chemin annoncé dans le 153. */
    static final class Setup {
        final int shareIndex;
        final int shareType;
        final String path;

        Setup(int shareIndex, int shareType, String path) {
            this.shareIndex = shareIndex;
            this.shareType = shareType;
            this.path = path;
        }
    }

    /**
     * Décode le message d'initialisation (544 octets) : index de partage (octet 4), type (octet 5), longueur du
     * chemin en caractères (octet 6), identifiant opaque de 8 octets (8..15), chemin UTF-16LE (à partir de 16, 248
     * caractères au plus).
     */
    static Setup parseSetup(byte[] b) {
        int index = b[4] & 0xFF;
        int type = b[5] & 0xFF;
        int chars = Math.min(b[6] & 0xFF, (SETUP_LENGTH - 16 - 16) / 2);
        return new Setup(index, type, new String(b, 16, chars * 2, StandardCharsets.UTF_16LE));
    }

    /**
     * Réponse à l'initialisation (16 octets) émise par le serveur natif pour un partage valide : version
     * {@code 00 01}, {@code 00 01}, taille de paquet {@code 0x1000}, puis les constantes {@code 0x102b},
     * {@code 0x2222} et {@code 6}.
     */
    static byte[] setupResponse() {
        return new byte[] {0x00, 0x01, 0x00, 0x01, 0x00, 0x10, 0x00, 0x00, 0x2b, 0x10, 0x22, 0x22, 0x06, 0, 0, 0};
    }

    static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | (b[o + 1] & 0xFF) << 8 | (b[o + 2] & 0xFF) << 16 | (b[o + 3] & 0xFF) << 24;
    }

    static void putLe32(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >> 8);
        b[o + 2] = (byte) (v >> 16);
        b[o + 3] = (byte) (v >> 24);
    }

    /**
     * En-tête de paquet serveur → BMC (64 octets) : longueur de la charge utile (8), numéro de séquence (12),
     * longueur totale des données lues par la commande (24), type de paquet (58 : 2 données, 4 état) et drapeau
     * « dernier paquet » (62).
     */
    static void putHeader(byte[] buf, int offset, int payload, int seq, int totalIn, int type, boolean last) {
        for (int i = 0; i < HEADER_LENGTH; i++) {
            buf[offset + i] = 0;
        }
        putLe32(buf, offset + 8, payload);
        putLe32(buf, offset + 12, seq);
        putLe32(buf, offset + 24, totalIn);
        buf[offset + 58] = (byte) type;
        buf[offset + 62] = (byte) (last ? FLAG_LAST : 0);
    }
}
