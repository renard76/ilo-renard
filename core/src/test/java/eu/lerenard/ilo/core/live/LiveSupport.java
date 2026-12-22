package eu.lerenard.ilo.core.live;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.ribcl.HttpRibclTransport;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.ribcl.RawRibclTransport;
import eu.lerenard.ilo.core.ribcl.RibclClient;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import eu.lerenard.ilo.core.ribcl.RibclTransport;
import eu.lerenard.ilo.core.tls.CertificatePin;
import eu.lerenard.ilo.core.tls.LegacyTls;
import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;
import org.junit.Assert;

/**
 * Configuration (variables d'environnement) et utilitaires des tests en direct. Rien de ce qui part vers
 * un iLO ne passe ailleurs que par un {@link SafetyGuard} ; lecture seule.
 */
final class LiveSupport {
    private static final int TIMEOUT_MS = 20_000;
    private static final Map<Generation, Boolean> POWER_OFF_CHECKED = new EnumMap<>(Generation.class);
    private static volatile String halted;

    private LiveSupport() {
    }

    static boolean enabled() {
        return "1".equals(System.getenv("ILO_LIVE"));
    }

    private static String env(String name) {
        String v = System.getenv(name);
        if (v == null || v.isEmpty()) {
            Assert.fail("Variable d'environnement " + name + " non définie");
        }
        return v;
    }

    static String host(Generation g) {
        return env(g == Generation.ILO2 ? "ILO2_HOST" : "ILO3_HOST");
    }

    static IloServer server(Generation g) {
        IloServer s = new IloServer();
        s.id = g.name();
        s.name = g.name();
        s.host = host(g);
        s.user = env("ILO_USER");
        s.password = env("ILO_PASSWORD");
        s.generation = g;
        return s;
    }

    static HttpWire.Opener opener(Generation g) {
        final String host = host(g);
        return () -> LegacyTls.open(host, 443, g, TIMEOUT_MS, CertificatePin.trustOnce());
    }

    /** Client RIBCL brut dont le transport est enveloppé par {@link SafetyGuard} (lecture seule). */
    static RibclClient guardedClient(Generation g) {
        IloServer s = server(g);
        RibclTransport t = g == Generation.ILO2
                ? new RawRibclTransport(opener(g))
                : new HttpRibclTransport(opener(g), s.host);
        return new RibclClient(new SafetyGuard(t), s.user, s.password);
    }

    /** Vérifie le garde-fou sur un bloc que le test enverra par une autre voie (par ex. une IloSession). */
    static void guard(String block) {
        new SafetyGuard(b -> "").check(block);
    }

    /**
     * Lit (lecture seule) et journalise l'état d'alimentation ; exige une valeur lisible, {@code ON} ou
     * {@code OFF}. Une seule lecture par génération et par JVM.
     */
    static synchronized void requirePowerReadable(Generation g) throws IOException {
        if (halted != null) {
            Assert.fail(halted);
        }
        if (POWER_OFF_CHECKED.containsKey(g)) {
            return;
        }
        String power = hostPower(g);
        System.out.println(g + " (" + host(g) + ") : HOST_POWER=" + power);
        if (!"ON".equals(power) && !"OFF".equals(power)) {
            halted = g + " (" + host(g) + ") : HOST_POWER illisible ou inattendu : " + power;
            Assert.fail(halted);
        }
        POWER_OFF_CHECKED.put(g, Boolean.TRUE);
    }

    /** {@code HOST_POWER} lu par {@code GET_HOST_POWER_STATUS}, ou null. */
    static String hostPower(Generation g) throws IOException {
        RibclResult r = guardedClient(g)
                .call("<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>");
        org.w3c.dom.Element e = r.first("GET_HOST_POWER");
        return e == null ? null : e.getAttribute("HOST_POWER");
    }
}
