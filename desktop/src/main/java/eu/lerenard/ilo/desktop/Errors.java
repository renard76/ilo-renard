package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.model.CommandFailedException;
import eu.lerenard.ilo.core.tls.CertificatePin;
import java.util.Locale;

/** Classement des erreurs de connexion pour l'interface. */
public final class Errors {
    private Errors() {
    }

    /** L'empreinte du certificat vu diffère de l'empreinte épinglée, ou {@code null}. */
    public static CertificatePin.CertificateMismatchException mismatch(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof CertificatePin.CertificateMismatchException) {
                return (CertificatePin.CertificateMismatchException) c;
            }
            if (c.getCause() == c) {
                break;
            }
        }
        return null;
    }

    /**
     * Identifiants refusés par l'iLO (heuristique : code RIBCL {@code 0x005F}, ou message qui parle de connexion, de
     * mot de passe ou d'authentification ; {@code HTTP 401/403} de la session web).
     */
    public static boolean isAuthFailure(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof CommandFailedException
                    && "0x005F".equalsIgnoreCase(((CommandFailedException) c).code())) {
                return true;
            }
            String m = c.getMessage();
            if (m != null) {
                String s = m.toLowerCase(Locale.ROOT);
                if (s.contains("login") || s.contains("password") || s.contains("mot de passe")
                        || s.contains("authent") || s.contains("credential") || s.contains("identifiant")
                        || s.contains("http 401") || s.contains("http 403")) {
                    return true;
                }
            }
            if (c.getCause() == c) {
                break;
            }
        }
        return false;
    }

    /** Message lisible d'une exception. */
    public static String describe(Throwable t) {
        CertificatePin.CertificateMismatchException m = mismatch(t);
        if (m != null) {
            return I18n.t("console.errors.cert_changed", Fingerprints.format(m.observed));
        }
        String s = t.getMessage();
        String top = s == null || s.isEmpty() ? t.getClass().getSimpleName() : s;
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String detail = root == t ? null : root.getMessage();
        return detail == null || detail.isEmpty() || top.contains(detail) ? top : top + " (" + detail + ")";
    }
}
