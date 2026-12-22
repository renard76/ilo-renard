package eu.lerenard.ilo.core.vmedia;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.IloSessionContext;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Montage d'une image CD locale via l'applet Virtual Media de l'iLO 2 (protocole décrit dans docs/protocol-ilo2.md). */
public final class Ilo2VirtualCdFactory implements VirtualCdFactory {
    private static final String APPLET_PAGE = "/vtd028.htm";
    private static final int TIMEOUT_MS = 15_000;
    private static final Pattern SEED = parameter("INFO0", "[0-9a-f]{32}");
    private static final Pattern PORT = parameter("INFO1", "[0-9]{1,5}");

    @Override
    public VirtualCd mount(IloSessionContext ctx, ImageSource img, VirtualCd.Listener listener) throws IOException {
        WebSession web = ctx.newWebSession();
        Socket socket = null;
        try {
            HttpWire.Response page = web.get(APPLET_PAGE);
            if (page.status != 200) {
                throw new IOException("HTTP " + page.status + " sur " + APPLET_PAGE);
            }
            String html = page.text();
            String seed = parameterValue(SEED, html, "INFO0");
            int port = Integer.parseInt(parameterValue(PORT, html, "INFO1"));
            if (port == 0 || port > 65535) {
                throw new IOException(Messages.t("media.ilo2.bad_port"));
            }
            socket = ctx.openTcp(port, TIMEOUT_MS);
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(TIMEOUT_MS);
            DataInputStream in = new DataInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            out.write(hello(seed));
            out.flush();
            byte[] reply = new byte[4];
            in.readFully(reply);
            int code = reply[0] & 0xFF;
            if (code != 0x20 || reply[1] != 0) {
                throw new IOException(rejection(code));
            }
            socket.setSoTimeout(1000);
            Ilo3VirtualCd cd = new Ilo3VirtualCd(in, out, img, listener, socket, web);
            cd.start();
            return cd;
        } catch (IOException | RuntimeException e) {
            if (socket != null) {
                try {
                    socket.close();
                } catch (IOException suppressed) {
                    e.addSuppressed(suppressed);
                }
            }
            try {
                web.close();
            } catch (RuntimeException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }

    /** Variables JavaScript de la page ({@code info0v="…";}) ou valeur du paramètre d'applet correspondant. */
    private static Pattern parameter(String name, String value) {
        return Pattern.compile("(?i)\\b" + name + "v?\\s*=\\s*(['\"])(" + value + ")\\1"
                + "|<param\\s+name\\s*=\\s*(['\"]?)" + name + "\\3\\s+value\\s*=\\s*(['\"])(" + value + ")\\4");
    }

    private static String parameterValue(Pattern pattern, String html, String name) throws IOException {
        Matcher match = pattern.matcher(html);
        if (!match.find()) {
            throw new IOException(name + " absent ou invalide sur " + APPLET_PAGE);
        }
        return match.group(2) != null ? match.group(2) : match.group(5);
    }

    /** Format de connexion standard de l'applet : CD-ROM image, condensé de la graine et de la clé initiale nulle. */
    private static byte[] hello(String seed) throws IOException {
        byte[] initial = new byte[32];
        for (int i = 0; i < 16; i++) {
            initial[i] = (byte) Integer.parseInt(seed.substring(2 * i, 2 * i + 2), 16);
        }
        byte[] digest;
        try {
            digest = MessageDigest.getInstance("MD5").digest(initial);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(Messages.t("media.ilo2.md5"), e);
        }
        byte[] hello = new byte[18];
        hello[0] = 0x10;
        hello[1] = (byte) 0x82;
        System.arraycopy(digest, 0, hello, 2, digest.length);
        return hello;
    }

    private static String rejection(int code) {
        switch (code) {
            case 33: return eu.lerenard.ilo.core.i18n.Messages.t("core.vmedia.ilo2.error.33");
            case 34: return eu.lerenard.ilo.core.i18n.Messages.t("core.vmedia.ilo2.error.34");
            case 35: return eu.lerenard.ilo.core.i18n.Messages.t("core.vmedia.ilo2.error.35");
            case 36: return eu.lerenard.ilo.core.i18n.Messages.t("core.vmedia.ilo2.error.36");
            case 37: return eu.lerenard.ilo.core.i18n.Messages.t("core.vmedia.ilo2.error.37");
            case 38: return eu.lerenard.ilo.core.i18n.Messages.t("core.vmedia.ilo2.error.38");
            default: return eu.lerenard.ilo.core.i18n.Messages.t("core.vmedia.ilo2.error.unknown", code);
        }
    }
}
