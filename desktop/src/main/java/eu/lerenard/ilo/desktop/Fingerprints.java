package eu.lerenard.ilo.desktop;

/** Présentation des empreintes SHA-256. */
public final class Fingerprints {
    private Fingerprints() {
    }

    /** {@code ab12…} → {@code AB:12:…}. */
    public static String format(String hex) {
        if (hex == null) {
            return I18n.t("dialog.fingerprint.none");
        }
        String h = hex.replace(":", "").toUpperCase(java.util.Locale.ROOT);
        StringBuilder b = new StringBuilder(h.length() + h.length() / 2);
        for (int i = 0; i < h.length(); i += 2) {
            if (i > 0) {
                b.append(':');
            }
            b.append(h, i, Math.min(h.length(), i + 2));
        }
        return b.toString();
    }
}
