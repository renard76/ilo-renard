package eu.lerenard.ilo.core;

import eu.lerenard.ilo.core.tls.CertificatePin;
import eu.lerenard.ilo.core.tls.LegacyTls;
import java.io.IOException;
import java.net.Socket;

/**
 * Fabrique de sessions : assemble transport RIBCL, session web et consoles selon la génération.
 * Aucune connexion n'est ouverte avant le premier appel ({@code ribcl}, {@code webGet}, console).
 */
public final class IloSessions {
    private IloSessions() {
    }

    /**
     * Ouvre une session ; la génération de {@code s} doit être renseignée. {@code pin} peut être null :
     * l'empreinte {@code s.pinnedCertSha256} est alors imposée si elle existe, sinon aucune vérification
     * (confiance à l'usage unique).
     */
    public static IloSession open(IloServer s, CertificatePin pin) throws IOException {
        if (s == null || s.host == null || s.host.isEmpty()) {
            throw new IloException(eu.lerenard.ilo.core.i18n.Messages.t("core.host.required"));
        }
        if (s.generation == null) {
            throw new IloException(eu.lerenard.ilo.core.i18n.Messages.t("core.generation.unknown"));
        }
        CertificatePin p = pin;
        if (!s.generation.isIlo()) {
            // LO100 : HTTP Digest en clair et console Mahogany, aucun certificat
            p = CertificatePin.trustOnce();
        } else if (p == null) {
            p = s.pinnedCertSha256 != null && !s.pinnedCertSha256.isEmpty()
                    ? CertificatePin.strict(s.pinnedCertSha256)
                    : CertificatePin.trustOnce();
        }
        return new IloSessionImpl(s, new IloContext(s, s.generation, p));
    }

    /** Se connecte en TLS et renvoie l'empreinte SHA-256 du certificat feuille (hexadécimal minuscule). */
    public static String fetchCertificateSha256(String host, Generation g) throws IOException {
        if (!g.isIlo()) {
            throw new IloException("Le LO100 n'a pas de certificat TLS");
        }
        CertificatePin pin = CertificatePin.trustOnce();
        Socket s = LegacyTls.open(host, IloContext.HTTPS_PORT, g, IloContext.TIMEOUT_MS, pin);
        try {
            return pin.observed();
        } finally {
            s.close();
        }
    }
}
