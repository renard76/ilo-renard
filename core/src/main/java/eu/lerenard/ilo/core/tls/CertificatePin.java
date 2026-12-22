package eu.lerenard.ilo.core.tls;

import eu.lerenard.ilo.core.i18n.Messages;
import java.util.Locale;

/** Politique d'épinglage du certificat feuille (SHA-256 hexadécimal minuscule). */
public final class CertificatePin {
    private final String expected;
    private volatile String observed;

    private CertificatePin(String expected) {
        this.expected = expected;
    }

    /** Accepte tout certificat et mémorise son empreinte. */
    public static CertificatePin trustOnce() {
        return new CertificatePin(null);
    }

    /** Refuse tout certificat dont l'empreinte diffère. */
    public static CertificatePin strict(String sha256Hex) {
        return new CertificatePin(sha256Hex.toLowerCase(Locale.ROOT).replace(":", ""));
    }

    /** Appelé par le client TLS avec l'empreinte du certificat feuille ; lève si elle est refusée. */
    public void check(String sha256Hex) throws java.io.IOException {
        observed = sha256Hex.toLowerCase(Locale.ROOT);
        if (expected != null && !expected.equals(observed)) {
            throw new CertificateMismatchException(expected, observed);
        }
    }

    /** Dernière empreinte vue, ou null avant la poignée de main. */
    public String observed() {
        return observed;
    }

    /** L'empreinte vue diffère de l'empreinte épinglée. */
    public static final class CertificateMismatchException extends java.io.IOException {
        private static final long serialVersionUID = 1L;
        public final String expected;
        public final String observed;

        public CertificateMismatchException(String expected, String observed) {
            super(Messages.t("core.tls.pin_mismatch"));
            this.expected = expected;
            this.observed = observed;
        }
    }
}
