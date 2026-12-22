package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Generation;
import java.awt.Component;
import java.util.List;
import java.util.function.Consumer;

/** Ce que les panneaux d'un tableau de bord peuvent demander à leur fenêtre. */
interface ServerContext {
    String serverName();

    Generation generation();

    Component dialogParent();

    /** Dernier état connu (peut être {@code null} avant la première lecture). */
    Snapshot last();

    List<PowerHistory.Sample> history();

    /** Travail avec session RIBCL ; {@code ok} et {@code failed} reviennent sur le thread Swing. */
    <T> void io(IoCall<T> call, Consumer<T> ok, Consumer<Throwable> failed);

    /** Travail sans session RIBCL (IPMI) ; rappels sur le thread Swing. */
    <T> void direct(ServerBackend.ServerCall<T> call, Consumer<T> ok, Consumer<Throwable> failed);

    /** Demande une actualisation périodique immédiate. */
    void refresh();

    void status(String text);

    /** Affiche l'erreur dans la barre d'état (et traite empreinte/identifiants). */
    void fail(Throwable t);
}
