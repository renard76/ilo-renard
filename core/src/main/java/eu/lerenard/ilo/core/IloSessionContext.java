package eu.lerenard.ilo.core;

import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.tls.CertificatePin;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.IOException;
import java.net.Socket;

/**
 * Ce qu'une console reçoit de la session : primitives réseau et session web. Implémenté par
 * {@code IloSessions}. Les consoles ouvrent leurs propres sockets KVM (TCP brut chiffré par
 * l'application : {@link #openTcp(int)}) et authentifient via {@link #newWebSession()}.
 */
public interface IloSessionContext {
    String host();

    String user();

    String password();

    Generation generation();

    CertificatePin pin();

    /** Socket TCP en clair (ports KVM : 23 iLO 2, rc_port/vm_port iLO 3). */
    Socket openTcp(int port, int timeoutMs) throws IOException;

    /** Socket TLS héritée vers le port HTTPS (443 par défaut). */
    Socket openTls(int port, int timeoutMs) throws IOException;

    /** Fabrique pour {@link HttpWire} vers le HTTPS de l'iLO. */
    HttpWire.Opener httpsOpener();

    /** Ouvre une nouvelle session web authentifiée (à fermer par l'appelant). */
    WebSession newWebSession() throws IOException;
}
