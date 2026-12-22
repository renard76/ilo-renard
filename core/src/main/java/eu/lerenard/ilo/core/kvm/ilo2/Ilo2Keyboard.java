package eu.lerenard.ilo.core.kvm.ilo2;

/**
 * Traduit des usages HID clavier (page 0x07) vers le protocole clavier de la console iLO 2, tel que
 * l'applet HP le produit (classes {@code cim} et {@code telnet}, clavier US) :
 * <ul>
 * <li>les caractères imprimables partent en ASCII ; Ctrl donne le caractère de contrôle ;</li>
 * <li>les modificateurs ne sont pas envoyés seuls : Maj, Ctrl, Alt préfixent la touche suivante par
 * {@code ESC [ 3}, {@code ESC [ 2}, {@code ESC [ 1} (priorité Maj &gt; Ctrl &gt; Alt, comme l'applet) ;</li>
 * <li>aucun message de relâchement n'existe pour ces touches (l'applet n'en émet que pour des
 * touches de claviers asiatiques) ;</li>
 * <li>Ctrl+Alt+Suppr est le message dédié {@code ESC [ 2 ESC [ 0x7F}.</li>
 * </ul>
 * Les touches sans équivalent (Verr. maj., Impr. écran, Pause, touche Windows, etc.) sont ignorées.
 */
final class Ilo2Keyboard {
    static final String CTRL_ALT_DEL = "\u001b[2\u001b[\u007f";

    private static final int MOD_LCTRL = 0xE0;
    private static final int MOD_LSHIFT = 0xE1;
    private static final int MOD_LALT = 0xE2;
    private static final int MOD_RCTRL = 0xE4;
    private static final int MOD_RSHIFT = 0xE5;
    private static final int MOD_RALT = 0xE6;

    /** Lettres de touches de fonction par niveau (aucun, Maj, Ctrl, Alt), de F1 à F12. */
    private static final String[] FUNCTION_KEYS = {
        "MYkw", "NZlx", "Oamy", "Pbnz", "Qco@", "Rdp[", "Seq\\", "Tfr]", "Ugs^", "Vht_",
        "Wiu`", "Xjv'"};

    private static final String UNSHIFTED = "abcdefghijklmnopqrstuvwxyz1234567890";
    private static final String SYMBOLS = "-=[]\\#;'`,./";
    private static final String SYMBOLS_SHIFTED = "_+{}|~:\"~<>?";
    private static final String DIGITS_SHIFTED = "!@#$%^&*()";

    private boolean lctrl;
    private boolean rctrl;
    private boolean lshift;
    private boolean rshift;
    private boolean lalt;
    private boolean ralt;

    boolean ctrl() {
        return lctrl || rctrl;
    }

    boolean shift() {
        return lshift || rshift;
    }

    boolean alt() {
        return lalt || ralt;
    }

    /** Relâche tous les modificateurs mémorisés. */
    void reset() {
        lctrl = rctrl = lshift = rshift = lalt = ralt = false;
    }

    /**
     * Touche enfoncée.
     *
     * @return octets à envoyer (caractères 0 à 255), ou chaîne vide si rien n'est à envoyer
     *         (modificateur, touche sans équivalent).
     */
    String keyDown(int usage) {
        if (setModifier(usage, true)) {
            return "";
        }
        if (usage == 0x4C && ctrl() && alt()) {
            return CTRL_ALT_DEL;
        }
        // Niveau de modificateur de l'applet : 0 aucun, 1 Maj, 2 Ctrl, 3 Alt.
        int level = shift() ? 1 : ctrl() ? 2 : alt() ? 3 : 0;
        if (usage >= 0x3A && usage <= 0x45) {
            return "\u001b[" + FUNCTION_KEYS[usage - 0x3A].charAt(level);
        }
        switch (usage) {
            case 0x28:
            case 0x58:
                return level == 0 ? "\r" : level == 1 ? "\u001b[3\r" : level == 2 ? "\n" : "\u001b[1\r";
            case 0x2A:
                return level == 0 ? "\b" : level == 1 ? "\u001b[3\b" : level == 2 ? "\u007f" : "\u001b[1\b";
            case 0x29:
                return prefix(level) + "\u001b";
            case 0x2B:
                return prefix(level) + "\t";
            case 0x49:
                return prefix(level) + "\u001b[L";
            case 0x4A:
                return prefix(level) + "\u001b[H";
            case 0x4B:
                return prefix(level) + "\u001b[I";
            case 0x4D:
                return prefix(level) + "\u001b[F";
            case 0x4E:
                return prefix(level) + "\u001b[G";
            case 0x4F:
                return prefix(level) + "\u001b[C";
            case 0x50:
                return prefix(level) + "\u001b[D";
            case 0x51:
                return prefix(level) + "\u001b[B";
            case 0x52:
                return prefix(level) + "\u001b[A";
            default:
                break;
        }
        int ch = character(usage, shift());
        if (ch < 0) {
            return "";
        }
        if (ctrl()) {
            // Caractère de contrôle, sans préfixe (le niveau 3 n'existe pas avec Ctrl enfoncé).
            return String.valueOf((char) controlChar(ch));
        }
        return (level == 3 ? "\u001b[1" : "") + (char) ch;
    }

    /** Touche relâchée : met à jour les modificateurs ; rien n'est jamais envoyé. */
    void keyUp(int usage) {
        setModifier(usage, false);
    }

    /** Caractères ASCII à envoyer pour {@code text} ; ce qui n'est pas du clavier US est ignoré. */
    static String textBytes(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int k = 0; k < text.length(); k++) {
            char c = text.charAt(k);
            if (c == '\n' || c == '\r') {
                sb.append('\r');
            } else if (c == '\t' || (c >= 0x20 && c <= 0x7E)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String prefix(int level) {
        return level == 1 ? "\u001b[3" : level == 2 ? "\u001b[2" : level == 3 ? "\u001b[1" : "";
    }

    private boolean setModifier(int usage, boolean down) {
        switch (usage) {
            case MOD_LCTRL:
                lctrl = down;
                return true;
            case MOD_RCTRL:
                rctrl = down;
                return true;
            case MOD_LSHIFT:
                lshift = down;
                return true;
            case MOD_RSHIFT:
                rshift = down;
                return true;
            case MOD_LALT:
                lalt = down;
                return true;
            case MOD_RALT:
                ralt = down;
                return true;
            case 0xE3:
            case 0xE7:
                return true; // touche Windows : sans équivalent dans ce protocole
            default:
                return false;
        }
    }

    /** Caractère US produit par l'usage, ou -1. */
    private static int character(int usage, boolean shift) {
        if (usage >= 0x04 && usage <= 0x1D) {
            char c = UNSHIFTED.charAt(usage - 0x04);
            return shift ? Character.toUpperCase(c) : c;
        }
        if (usage >= 0x1E && usage <= 0x27) {
            return shift ? DIGITS_SHIFTED.charAt(usage - 0x1E) : UNSHIFTED.charAt(26 + usage - 0x1E);
        }
        if (usage == 0x2C) {
            return ' ';
        }
        if (usage >= 0x2D && usage <= 0x38) {
            return shift ? SYMBOLS_SHIFTED.charAt(usage - 0x2D) : SYMBOLS.charAt(usage - 0x2D);
        }
        // Pavé numérique (Verr. num. supposé actif)
        if (usage == 0x54) {
            return '/';
        }
        if (usage == 0x55) {
            return '*';
        }
        if (usage == 0x56) {
            return '-';
        }
        if (usage == 0x57) {
            return '+';
        }
        if (usage >= 0x59 && usage <= 0x62) {
            return UNSHIFTED.charAt(26 + usage - 0x59);
        }
        if (usage == 0x63) {
            return '.';
        }
        if (usage == 0x4C) {
            return 0x7F;
        }
        return -1;
    }

    private static int controlChar(int ch) {
        if (ch >= 'a' && ch <= 'z') {
            return ch - 'a' + 1;
        }
        if (ch >= 'A' && ch <= 'Z') {
            return ch - 'A' + 1;
        }
        switch (ch) {
            case '[':
            case '{':
                return 0x1B;
            case '\\':
            case '|':
                return 0x1C;
            case ']':
            case '}':
                return 0x1D;
            case '^':
                return 0x1E;
            case '_':
                return 0x1F;
            case '@':
                return 0;
            default:
                return ch;
        }
    }
}
