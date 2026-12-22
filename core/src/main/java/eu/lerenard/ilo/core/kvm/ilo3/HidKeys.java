package eu.lerenard.ilo.core.kvm.ilo3;

/** Table caractère → usage HID clavier (page 0x07), disposition US. */
final class HidKeys {
    private HidKeys() {
    }

    /** Caractère non décalé de l'usage {@code 0x04 + index}. */
    private static final String UNSHIFTED = "abcdefghijklmnopqrstuvwxyz1234567890\n\u001b\b\t -=[]\\#;'`,./";
    /** Caractère obtenu avec Maj ; {@code '\0'} si aucun. */
    private static final String SHIFTED =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZ!@#$%^&*()\0\0\0\0\0_+{}|\0:\"~<>?";

    /** Usage HID et indicateur Maj (0 ou 1) d'un caractère, ou {@code null} s'il n'a pas de touche US. */
    static int[] fromChar(char c) {
        if (c == 0) {
            return null;
        }
        int i = UNSHIFTED.indexOf(c);
        if (i >= 0) {
            return new int[] {0x04 + i, 0};
        }
        int j = SHIFTED.indexOf(c);
        if (j >= 0) {
            return new int[] {0x04 + j, 1};
        }
        return null;
    }
}
