package eu.lerenard.ilo.core.web;

import eu.lerenard.ilo.core.ribcl.HttpWire;
import java.io.Closeable;
import java.io.IOException;

/**
 * Session web authentifiée d'un iLO (iLO 2 : cookies hp-iLO-*, iLO 3 : cookie sessionKey).
 * Une seule session web à la fois par iLO 2 : toujours {@link #close()} dans un {@code finally}.
 */
public interface WebSession extends Closeable {
    /** GET authentifié ; les cookies de session sont ajoutés. */
    HttpWire.Response get(String path) throws IOException;

    /** POST authentifié (corps brut). */
    HttpWire.Response post(String path, String contentType, byte[] body) throws IOException;

    /** Valeur de l'en-tête {@code Cookie} de la session. */
    String cookieHeader();

    /** Clé de session (iLO 3 : {@code session_key} ; iLO 2 : clé issue de la page de login), ou null. */
    String sessionKey();

    /** Déconnexion web ; idempotente. */
    @Override
    void close();
}
