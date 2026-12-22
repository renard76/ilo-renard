package eu.lerenard.ilo.core.vmedia;

import eu.lerenard.ilo.core.IloSessionContext;
import java.io.IOException;

/** Variante du protocole de montage local par génération d'iLO. */
public interface VirtualCdFactory {
    /** Monte {@code img} comme CD-ROM virtuel ; le {@code VirtualCd} renvoyé prend la propriété de l'image. */
    VirtualCd mount(IloSessionContext ctx, ImageSource img, VirtualCd.Listener l) throws IOException;
}
