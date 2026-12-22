/*
 * Comportement inspiré de Firstlight (Copyright 2026 Benjamin Dittmaier, Apache-2.0, https://github.com/ThatIsCraZy/Firstlight)
 * et vérifié contre l'applet Java de l'iLO 3. Voir THIRD_PARTY_NOTICES.md et docs/protocol-ilo3.md.
 */
package eu.lerenard.ilo.core.vmedia;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.IloSessionContext;
import eu.lerenard.ilo.core.kvm.ilo3.Ilo3RcInfo;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Média virtuel local d'un iLO 3 : connexion TCP au {@code vm_port} de {@code /json/rc_info} (17988 par défaut),
 * message d'accueil de 34 octets {@code 0x10 | périphérique | clé de session de 32 octets masquée par XOR avec le
 * texte de enc_key}, réponse de 4 octets {@code 20 00 mineur majeur}, puis tunnel SCSI en clair (pas de
 * chiffrement applicatif sur ce canal). Voir {@code docs/protocol-ilo3.md}, section « Média virtuel ».
 *
 * <p>Jamais exercé contre un iLO réel (règle de sécurité du projet : aucun montage de média sur les serveurs de
 * test) ; la poignée de main est testée contre un faux iLO local.
 */
public final class Ilo3VirtualCdFactory implements VirtualCdFactory {
    static final int DEVICE_CDROM = 2;
    /** Bit de l'octet « périphérique » positionné par l'applet quand la source est un fichier image. */
    static final int FLAG_IMAGE_FILE = 0x80;

    public Ilo3VirtualCdFactory() {
    }

    @Override
    public VirtualCd mount(IloSessionContext ctx, ImageSource img, VirtualCd.Listener l) throws IOException {
        WebSession web = ctx.newWebSession();
        try {
            Ilo3RcInfo rc = Ilo3RcInfo.fetch(web);
            if (rc.vmPort < 1 || rc.vmPort > 65535 || rc.hasFeature("OFF_VIRTUAL_MEDIA")) {
                throw new IOException(Messages.t("media.ilo3.unavailable"));
            }
            String key = web.sessionKey();
            if (key == null || key.isEmpty()) {
                throw new IOException(Messages.t("kvm.ilo3.session_key_missing"));
            }
            byte[] sk = key.getBytes(StandardCharsets.ISO_8859_1);
            IOException first = null;
            // L'applet de l'iLO 3 annonce un fichier image par le bit 0x80 ; Firstlight (iLO 4) envoie 0x02 seul.
            // Aucune des deux variantes n'a pu être vérifiée en direct : on essaie la première, puis l'autre.
            int[] variants = {DEVICE_CDROM | FLAG_IMAGE_FILE, DEVICE_CDROM};
            for (int device : variants) {
                Socket s = ctx.openTcp(rc.vmPort, 15000);
                try {
                    return connect(s, rc, sk, device, img, l, web);
                } catch (HandshakeRejected e) {
                    first = first == null ? e : first;
                    closeQuietly(s);
                    if (e.code == 33 || e.code == 35 || e.code == 36 || e.code == 38) {
                        throw e;
                    }
                } catch (IOException | RuntimeException e) {
                    closeQuietly(s);
                    throw e;
                }
            }
            throw first;
        } catch (IOException | RuntimeException e) {
            web.close();
            throw e;
        }
    }

    /** Refus de l'iLO à la poignée de main : premier octet de la réponse. */
    static final class HandshakeRejected extends IOException {
        private static final long serialVersionUID = 1L;
        final int code;

        HandshakeRejected(int code) {
            super(describe(code));
            this.code = code;
        }

        private static String describe(int code) {
            switch (code) {
                case 33:
                    return Messages.t("media.ilo3.err.connected");
                case 34:
                    return Messages.t("media.ilo3.err.bad_key");
                case 35:
                    return Messages.t("media.ilo3.err.unlicensed");
                case 36:
                    return Messages.t("media.ilo3.err.expired");
                case 37:
                    return Messages.t("media.ilo3.err.unconfigured");
                case 38:
                    return Messages.t("media.ilo3.err.auth");
                default:
                    return Messages.t("media.ilo3.err.unknown", String.valueOf(code));
            }
        }
    }

    /** Message d'accueil de 34 octets. */
    static byte[] hello(int device, byte[] sessionKey, Ilo3RcInfo rc) throws IOException {
        if (sessionKey.length > 32) {
            throw new IOException(Messages.t("kvm.ilo3.session_key_long"));
        }
        byte[] out = new byte[34];
        out[0] = 0x10;
        out[1] = (byte) device;
        System.arraycopy(sessionKey, 0, out, 2, sessionKey.length);
        if (rc.hasFeature("ENCRYPT_VMKEY")) {
            byte[] mask = rc.encKeyText.getBytes(StandardCharsets.ISO_8859_1);
            for (int i = 0; i < sessionKey.length; i++) {
                out[2 + i] ^= mask[i % mask.length];
            }
        }
        return out;
    }

    /** Poignée de main sur une socket déjà ouverte puis démarrage du tunnel SCSI. */
    static VirtualCd connect(Socket s, Ilo3RcInfo rc, byte[] sessionKey, int device, ImageSource img,
            VirtualCd.Listener l, java.io.Closeable web) throws IOException {
        s.setTcpNoDelay(true);
        s.setSoTimeout(15000);
        OutputStream out = s.getOutputStream();
        InputStream in = s.getInputStream();
        out.write(hello(device, sessionKey, rc));
        out.flush();
        byte[] r = new byte[4];
        int off = 0;
        while (off < 4) {
            int n = in.read(r, off, 4 - off);
            if (n < 0) {
                throw new IOException(Messages.t("media.ilo3.closed_handshake"));
            }
            off += n;
        }
        if ((r[0] & 0xFF) != 0x20 || r[1] != 0) {
            throw new HandshakeRejected(r[0] & 0xFF);
        }
        s.setSoTimeout(1000);
        Ilo3VirtualCd cd = new Ilo3VirtualCd(in, out, img, l, s, web);
        cd.start();
        return cd;
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // fermeture best effort
        }
    }
}
