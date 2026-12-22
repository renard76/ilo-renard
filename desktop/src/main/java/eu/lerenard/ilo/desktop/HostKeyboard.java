package eu.lerenard.ilo.desktop;

import java.util.Locale;

/**
 * Disposition du clavier du serveur distant, indépendante du clavier local : un caractère tapé est converti en la
 * frappe (usage HID + modificateur) qui le produit sur la disposition distante.
 */
public enum HostKeyboard {
    QWERTY("console.keyboard.qwerty"),
    AZERTY("console.keyboard.azerty");

    /** Maj requis, dans les bits hauts d'une frappe. */
    public static final int SHIFT = 0x100;
    /** Alt Gr requis, dans les bits hauts d'une frappe. */
    public static final int ALT_GR = 0x200;

    // Les caractères sont dans l'ordre des usages HID, à partir de 0x04, pas dans l'ordre visuel.
    private static final String FR_PLAIN = "qbcdefghijkl,noparstuvzxyw&é\"'(-è_çà\n\0\b\t )=\0$*\0mù²;:!";
    private static final String FR_SHIFT = "QBCDEFGHIJKL?NOPARSTUVZXYW1234567890\0\0\0\0\0°+\0£µ\0M%\0./§";
    private static final String FR_ALT_GR = "~#{[|`\\^@]}";
    private static final int[] FR_ALT_GR_USAGES = {0x1f, 0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x2d, 0x2e};
    private static final String US_PLAIN = "abcdefghijklmnopqrstuvwxyz1234567890\n\0\b\t -=[]\\\0;'`,./";
    private static final String US_SHIFT = "ABCDEFGHIJKLMNOPQRSTUVWXYZ!@#$%^&*()\0\0\0\0\0_+{}|\0:\"~<>?";

    private final String label;

    HostKeyboard(String label) {
        this.label = label;
    }

    public static HostKeyboard parse(String s) {
        if (s != null) {
            try {
                return valueOf(s.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // valeur inconnue : disposition par défaut
            }
        }
        return AZERTY;
    }

    /**
     * Usage HID dans l'octet bas, modificateur éventuel ({@link #SHIFT}, {@link #ALT_GR}) dans les bits hauts ;
     * 0 si le caractère n'a pas de frappe sur cette disposition. {@code extended} autorise les caractères Alt Gr
     * (iLO 3 uniquement : la console de l'iLO 2 n'envoie pas Alt Gr de façon fiable).
     */
    public int stroke(int ch, boolean extended) {
        if (ch == '\r') {
            ch = '\n';
        }
        if (ch <= 0) {
            return 0;
        }
        if (this == QWERTY) {
            int index = US_PLAIN.indexOf(ch);
            if (index >= 0) {
                return index + 0x04;
            }
            index = US_SHIFT.indexOf(ch);
            return index < 0 ? 0 : (index + 0x04) | SHIFT;
        }
        int index = FR_PLAIN.indexOf(ch);
        if (index >= 0) {
            return index + 0x04;
        }
        index = FR_SHIFT.indexOf(ch);
        if (index >= 0) {
            return (index + 0x04) | SHIFT;
        }
        if (!extended) {
            return 0;
        }
        if (ch == '<' || ch == '>') {
            return 0x64 | (ch == '>' ? SHIFT : 0);
        }
        if (ch == '€') {
            return 0x08 | ALT_GR;
        }
        index = FR_ALT_GR.indexOf(ch);
        return index < 0 ? 0 : FR_ALT_GR_USAGES[index] | ALT_GR;
    }

    @Override
    public String toString() {
        return I18n.t(label);
    }
}
