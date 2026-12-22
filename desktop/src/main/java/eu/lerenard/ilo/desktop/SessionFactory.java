package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.IloSessions;
import java.io.IOException;

/** Ouvre une session vers un contrôleur de gestion. Remplaçable dans les tests. */
@FunctionalInterface
interface SessionFactory {
    IloSession open(IloServer server) throws IOException;

    /**
     * Session réelle : empreinte obligatoire sur iLO, absente sur LO100 (console et média sans TLS).
     */
    SessionFactory DEFAULT = server -> {
        if (server.generation == Generation.LO100 && hasPin(server)) {
            throw new IloException(I18n.f("Ce profil LO100 contient une empreinte TLS : vérifier le type de contrôleur et corriger le profil avant toute connexion en clair."));
        }
        if (server.generation != Generation.LO100 && !hasPin(server)) {
            throw new IloException(I18n.f("Aucune empreinte de certificat épinglée pour ce serveur : modifier le profil pour la confirmer"));
        }
        return IloSessions.open(server, null);
    };

    static boolean hasPin(IloServer server) {
        return server.pinnedCertSha256 != null && !server.pinnedCertSha256.isEmpty();
    }
}
