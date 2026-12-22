package eu.lerenard.ilo.core.ribcl;

import java.io.IOException;

/** Envoie un document RIBCL complet (en-tête XML compris côté implémentation) et renvoie la réponse brute. */
public interface RibclTransport {
    String exchange(String ribclBody) throws IOException;
}
