package eu.lerenard.ilo.core.kvm.ilo3;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Réponse de {@code GET /json/rc_info} d'un iLO 3 : ports du canal console et du média virtuel, clé de
 * chiffrement, fonctions optionnelles. Contient une clé secrète : ne jamais la journaliser.
 */
public final class Ilo3RcInfo {
    public final int rcPort;
    public final int vmPort;
    /** {@code enc_key} en texte hexadécimal (32 caractères) : sert à masquer les clés de session. */
    public final String encKeyText;
    /** Les 16 premiers octets de {@code enc_key} : clé RC4/AES du flux vidéo et des entrées. */
    public final byte[] encKey;
    public final String protocolVersion;
    public final String optionalFeatures;

    Ilo3RcInfo(int rcPort, int vmPort, String encKeyText, String protocolVersion, String optionalFeatures)
            throws IOException {
        this.rcPort = rcPort;
        this.vmPort = vmPort;
        this.encKeyText = encKeyText;
        this.protocolVersion = protocolVersion;
        this.optionalFeatures = optionalFeatures == null ? "" : optionalFeatures;
        if (rcPort < 1 || rcPort > 65535) {
            throw new IOException("rc_port invalide : " + rcPort);
        }
        if (encKeyText == null || encKeyText.length() < 32) {
            throw new IOException("enc_key absente ou trop courte dans rc_info");
        }
        this.encKey = new byte[16];
        for (int i = 0; i < 16; i++) {
            int hi = Character.digit(encKeyText.charAt(2 * i), 16);
            int lo = Character.digit(encKeyText.charAt(2 * i + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IOException(Messages.t("kvm.ilo3.enc_key"));
            }
            encKey[i] = (byte) (hi << 4 | lo);
        }
    }

    public boolean hasFeature(String name) {
        for (String f : optionalFeatures.split(";")) {
            if (f.trim().equals(name)) {
                return true;
            }
        }
        return false;
    }

    /** Lit {@code /json/rc_info} avec une session web déjà authentifiée. */
    public static Ilo3RcInfo fetch(WebSession web) throws IOException {
        HttpWire.Response r = web.get("/json/rc_info");
        if (r.status != 200) {
            throw new IOException("rc_info : HTTP " + r.status);
        }
        return parse(new String(r.body, StandardCharsets.UTF_8));
    }

    public static Ilo3RcInfo parse(String json) throws IOException {
        Map<String, String> m = flatJson(json);
        int rc = intOf(m.get("rc_port"));
        int vm = intOf(m.get("vm_port"));
        return new Ilo3RcInfo(rc, vm, m.get("enc_key"), m.get("protocol_version"), m.get("optional_features"));
    }

    private static int intOf(String s) {
        if (s == null) {
            return 0;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Lecteur JSON minimal pour un objet plat (chaînes, nombres, booléens, null). Les valeurs imbriquées sont
     * ignorées.
     */
    static Map<String, String> flatJson(String s) throws IOException {
        Map<String, String> out = new HashMap<>();
        int[] p = {0};
        skipWs(s, p);
        expect(s, p, '{');
        skipWs(s, p);
        if (peek(s, p) == '}') {
            return out;
        }
        while (true) {
            skipWs(s, p);
            String key = readString(s, p);
            skipWs(s, p);
            expect(s, p, ':');
            skipWs(s, p);
            char c = peek(s, p);
            String value;
            if (c == '"') {
                value = readString(s, p);
            } else if (c == '{' || c == '[') {
                skipNested(s, p);
                value = null;
            } else {
                int start = p[0];
                while (p[0] < s.length() && ",}".indexOf(s.charAt(p[0])) < 0) {
                    p[0]++;
                }
                value = s.substring(start, p[0]).trim();
                if (value.equals("null")) {
                    value = null;
                }
            }
            if (value != null) {
                out.put(key, value);
            }
            skipWs(s, p);
            char d = peek(s, p);
            p[0]++;
            if (d == '}') {
                return out;
            }
            if (d != ',') {
                throw new IOException("JSON invalide dans rc_info");
            }
        }
    }

    private static char peek(String s, int[] p) throws IOException {
        if (p[0] >= s.length()) {
            throw new IOException(Messages.t("kvm.ilo3.json_truncated"));
        }
        return s.charAt(p[0]);
    }

    private static void expect(String s, int[] p, char c) throws IOException {
        if (peek(s, p) != c) {
            throw new IOException("JSON invalide dans rc_info");
        }
        p[0]++;
    }

    private static void skipWs(String s, int[] p) {
        while (p[0] < s.length() && Character.isWhitespace(s.charAt(p[0]))) {
            p[0]++;
        }
    }

    private static String readString(String s, int[] p) throws IOException {
        expect(s, p, '"');
        StringBuilder b = new StringBuilder();
        while (true) {
            char c = peek(s, p);
            p[0]++;
            if (c == '"') {
                return b.toString();
            }
            if (c == '\\') {
                char e = peek(s, p);
                p[0]++;
                switch (e) {
                    case 'n':
                        b.append('\n');
                        break;
                    case 't':
                        b.append('\t');
                        break;
                    case 'r':
                        b.append('\r');
                        break;
                    case 'u':
                        if (p[0] + 4 > s.length()) {
                            throw new IOException(Messages.t("kvm.ilo3.json_truncated"));
                        }
                        b.append((char) Integer.parseInt(s.substring(p[0], p[0] + 4), 16));
                        p[0] += 4;
                        break;
                    default:
                        b.append(e);
                        break;
                }
            } else {
                b.append(c);
            }
        }
    }

    private static void skipNested(String s, int[] p) throws IOException {
        int depth = 0;
        while (true) {
            char c = peek(s, p);
            if (c == '"') {
                readString(s, p);
                continue;
            }
            p[0]++;
            if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                if (--depth == 0) {
                    return;
                }
            }
        }
    }
}
