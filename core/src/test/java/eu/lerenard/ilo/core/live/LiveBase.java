package eu.lerenard.ilo.core.live;

import eu.lerenard.ilo.core.Generation;
import org.junit.Assume;
import org.junit.BeforeClass;

/** Base des tests en direct : ignorés sans {@code ILO_LIVE=1} ; l'état d'alimentation doit être lisible (ON ou OFF). */
public abstract class LiveBase {
    @BeforeClass
    public static void liveGate() throws Exception {
        Assume.assumeTrue("ILO_LIVE != 1 : tests en direct ignorés", LiveSupport.enabled());
        for (Generation g : Generation.ilos()) {
            LiveSupport.requirePowerReadable(g);
        }
    }
}
