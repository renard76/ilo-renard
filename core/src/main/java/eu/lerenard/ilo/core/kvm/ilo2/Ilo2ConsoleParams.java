package eu.lerenard.ilo.core.kvm.ilo2;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.IloException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Paramètres de l'applet console, lus dans les variables JavaScript de {@code /drc2fram.htm}
 * ({@code info0="…"; infob="…";}), que la page recopie dans les balises {@code <PARAM>}.
 */
final class Ilo2ConsoleParams {
    private static final Pattern VAR = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_.$])(info0|info1|info6|infoa|infob|infoc|infod|rcseize_rcinuse|index_rcseize|rcseize_timeout)\\s*=\\s*\"?([^\";\\r\\n]*)\"?\\s*;");

    final String info0;
    /** INFO1 : seule sa présence compte. */
    final boolean info1Present;
    final int port;
    final boolean encrypted;
    final byte[] decryptSeed;
    final byte[] encryptSeed;
    final int keyIndex;
    /** {@code rcseize_rcinuse=1} : un autre client occupe la console. */
    final boolean inUse;
    /** {@code index_rcseize=0} : l'administrateur autorise la prise de contrôle (bouton « Acquire »). */
    final boolean seizeAllowed;
    /** {@code rcseize_timeout} : délai en secondes avant que le bouton « Acquire » soit actif. */
    final int seizeDelaySeconds;

    private Ilo2ConsoleParams(String info0, boolean info1Present, int port, boolean encrypted, byte[] decryptSeed,
            byte[] encryptSeed, int keyIndex, boolean inUse, boolean seizeAllowed, int seizeDelaySeconds) {
        this.seizeAllowed = seizeAllowed;
        this.seizeDelaySeconds = seizeDelaySeconds;
        this.info0 = info0;
        this.info1Present = info1Present;
        this.port = port;
        this.encrypted = encrypted;
        this.decryptSeed = decryptSeed;
        this.encryptSeed = encryptSeed;
        this.keyIndex = keyIndex;
        this.inUse = inUse;
    }

    static Ilo2ConsoleParams parse(String page) throws IloException {
        Map<String, String> v = new HashMap<>();
        Matcher m = VAR.matcher(page);
        while (m.find()) {
            String name = m.group(1).toLowerCase(java.util.Locale.ROOT);
            if (!v.containsKey(name)) {
                v.put(name, m.group(2).trim());
            }
        }
        boolean inUse = "1".equals(v.get("rcseize_rcinuse"));
        boolean encrypted = "1".equals(v.get("infoa"));
        String info0 = v.get("info0");
        byte[] dec = null;
        byte[] enc = null;
        int keyIndex = 0;
        if (encrypted && !inUse) {
            dec = hex16(v.get("infob"), "INFOB");
            enc = hex16(v.get("infoc"), "INFOC");
            String idx = v.get("infod");
            if (idx != null) {
                try {
                    keyIndex = (int) Long.parseLong(idx);
                } catch (NumberFormatException e) {
                    keyIndex = 0;
                }
            }
        }
        if (!inUse && (info0 == null || info0.isEmpty())) {
            throw new IloException(Messages.t("kvm.ilo2.info0_missing"));
        }
        int port = 23;
        String p = v.get("info6");
        if (p != null) {
            try {
                port = Integer.parseInt(p);
            } catch (NumberFormatException e) {
                port = 23;
            }
        }
        boolean seizeAllowed = "0".equals(v.get("index_rcseize"));
        int seizeDelay = 0;
        try {
            seizeDelay = Math.max(0, Integer.parseInt(String.valueOf(v.get("rcseize_timeout"))));
        } catch (NumberFormatException e) {
            seizeDelay = 0;
        }
        return new Ilo2ConsoleParams(info0, v.containsKey("info1"), port, encrypted, dec, enc, keyIndex, inUse,
                seizeAllowed, seizeDelay);
    }

    private static byte[] hex16(String s, String name) throws IloException {
        if (s == null || s.length() < 32) {
            throw new IloException(name + " absent ou invalide dans drc2fram.htm");
        }
        byte[] b = new byte[16];
        try {
            for (int i = 0; i < 16; i++) {
                b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
            }
        } catch (NumberFormatException e) {
            throw new IloException(Messages.t("kvm.ilo2.bad_key", name));
        }
        return b;
    }

    /**
     * Chaîne de connexion de l'applet ({@code remcons.init_params} / {@code parse_login}) :
     * {@code ESC [ 7 ESC [ 9 [ESC [ 4] <ticket décodé>}. Dans le ticket Base64, chaque octet {@code ':'}
     * redevient {@code CR} ; un {@code CR} final est ajouté. Octets 0 à 255 (ISO-8859-1).
     */
    byte[] loginString() throws IloException {
        String ticket;
        if (info0.startsWith("Compaq-RIB-Login=")) {
            if (info0.length() < 106) {
                throw new IloException("INFO0 (Compaq-RIB-Login) trop court");
            }
            ticket = "\u001b[!" + info0.substring(17, 73) + '\r' + info0.substring(74, 106) + '\r';
        } else {
            byte[] raw;
            try {
                raw = Base64.getMimeDecoder().decode(info0);
            } catch (IllegalArgumentException e) {
                throw new IloException("INFO0 n'est pas du Base64 valide");
            }
            StringBuilder sb = new StringBuilder(raw.length + 1);
            for (byte b : raw) {
                sb.append(b == ':' ? '\r' : (char) (b & 0xFF));
            }
            if (sb.length() != 0) {
                sb.append('\r');
            }
            ticket = sb.toString();
        }
        if (ticket.isEmpty()) {
            throw new IloException("INFO0 vide");
        }
        String login = ticket;
        if (info1Present) {
            login = "\u001b[4" + login;
        }
        login = "\u001b[7\u001b[9" + login;
        return login.getBytes(StandardCharsets.ISO_8859_1);
    }
}
