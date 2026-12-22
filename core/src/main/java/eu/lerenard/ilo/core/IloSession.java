package eu.lerenard.ilo.core;

import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameSink;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.io.Closeable;
import java.io.IOException;

/** Session ouverte vers un iLO. Bloquante ; jamais appelée depuis le thread UI. */
public interface IloSession extends Closeable {
    IloServer server();

    Generation generation();

    /**
     * Envoie un ou plusieurs blocs ({@code <SERVER_INFO MODE="read">…</SERVER_INFO>}, etc.) enveloppés
     * dans RIBCL/LOGIN, et renvoie la réponse analysée.
     */
    RibclResult ribcl(String block) throws IOException;

    /** GET d'une page web de l'iLO (session web ouverte à la demande, fermée à {@link #close()}). */
    String webGet(String path) throws IOException;

    /**
     * Monte une image locale comme CD-ROM virtuel sur iLO 2, iLO 3 ou LO100.
     * L'image reste en lecture seule ; le {@code VirtualCd} renvoyé doit être fermé par l'appelant.
     */
    eu.lerenard.ilo.core.vmedia.VirtualCd mountVirtualCd(
            eu.lerenard.ilo.core.vmedia.ImageSource img, eu.lerenard.ilo.core.vmedia.VirtualCd.Listener l)
            throws IOException;

    /** Ouvre la console distante ; lève {@code ConsoleBusyException} si elle est utilisée. */
    ConsoleSession openConsole(FrameSink sink, ConsoleMode mode) throws IOException;

    @Override
    void close();
}
