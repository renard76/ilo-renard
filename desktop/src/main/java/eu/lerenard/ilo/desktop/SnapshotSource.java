package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import java.io.IOException;

/**
 * Lecture périodique de l'état d'un serveur. Point d'extension par génération : une implémentation par famille de
 * contrôleur ({@link RibclSnapshotSource} pour iLO 2/3, {@link Lo100SnapshotSource} pour le LO100).
 */
interface SnapshotSource {
    /** Lit l'état ; échoue seulement si l'état d'alimentation est illisible. Bloquant. */
    Snapshot read(IloServer server, Snapshot previous) throws IOException;

    /** Intervalle d'actualisation en secondes. */
    int refreshSeconds();

    /** Source de la génération, ou {@code null} si cette application ne la prend pas en charge. */
    static SnapshotSource forGeneration(Generation g, SessionFactory factory) {
        if (g == Generation.ILO2 || g == Generation.ILO3) {
            return new RibclSnapshotSource(g, factory);
        }
        if (g == Generation.LO100) {
            return new Lo100SnapshotSource();
        }
        return null;
    }
}
