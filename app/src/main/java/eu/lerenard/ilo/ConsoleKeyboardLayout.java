package eu.lerenard.ilo;

/** Disposition du clavier de l’hôte, indépendante du clavier utilisé sur Android. */
enum ConsoleKeyboardLayout {
    QWERTY,
    AZERTY;

    static final int SHIFT = 0x100;
    static final int ALT_GR = 0x200;

    // Les caractères sont dans l’ordre des usages HID, à partir de 0x04, pas dans l’ordre visuel.
    private static final String FR_PLAIN = "qbcdefghijkl,noparstuvzxyw&é\"'(-è_çà\n\0\b\t )=\0$*\0mù²;:!";
    private static final String FR_SHIFT = "QBCDEFGHIJKL?NOPARSTUVZXYW1234567890\0\0\0\0\0°+\0£µ\0M%\0./§";
    private static final String FR_ALT_GR = "~#{[|`\\^@]}";
    private static final int[] FR_ALT_GR_USAGES = {0x1f, 0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x2d, 0x2e};

    /** Usage HID dans l’octet bas, modificateur éventuel dans les bits hauts ; 0 si non représentable. */
    int stroke(int ch, boolean extended) {
        if (ch == '\r') {
            ch = '\n';
        }
        if (this == QWERTY) {
            return usStroke(ch);
        }
        if (ch <= 0) {
            return 0;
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

    private static int usStroke(int ch) {
        if (ch <= 0) {
            return 0;
        }
        int index = "abcdefghijklmnopqrstuvwxyz1234567890\n\0\b\t -=[]\\\0;'`,./".indexOf(ch);
        if (index >= 0) {
            return index + 0x04;
        }
        index = "ABCDEFGHIJKLMNOPQRSTUVWXYZ!@#$%^&*()\0\0\0\0\0_+{}|\0:\"~<>?".indexOf(ch);
        return index < 0 ? 0 : (index + 0x04) | SHIFT;
    }

    boolean supports(CharSequence text, boolean extended) {
        for (int i = 0; i < text.length(); i++) {
            if (stroke(text.charAt(i), extended) == 0) {
                return false;
            }
        }
        return true;
    }
}
