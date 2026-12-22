package eu.lerenard.ilo.core.kvm;

import eu.lerenard.ilo.core.IloSessionContext;
import java.io.IOException;

/**
 * Point d'extension des consoles. Implémenté par {@code kvm.ilo2.Ilo2Console} et
 * {@code kvm.ilo3.Ilo3Console}, chacune avec un constructeur public sans argument.
 */
public interface ConsoleFactory {
    ConsoleSession open(IloSessionContext ctx, FrameSink sink, ConsoleMode mode) throws IOException;
}
