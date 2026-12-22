package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.IloSession;
import java.io.IOException;

/** Travail bloquant exécuté hors du thread Swing avec une session ouverte (fermée ensuite). */
@FunctionalInterface
interface IoCall<T> {
    T apply(IloSession session) throws IOException;
}
