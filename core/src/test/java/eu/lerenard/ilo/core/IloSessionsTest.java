package eu.lerenard.ilo.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.kvm.ConsoleFactory;
import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameSink;
import java.io.IOException;
import org.junit.Test;

public class IloSessionsTest {
    public static final class FakeFactory implements ConsoleFactory {
        @Override
        public ConsoleSession open(IloSessionContext ctx, FrameSink sink, ConsoleMode mode) {
            return null;
        }
    }

    private static IloServer server(Generation g) {
        IloServer s = new IloServer();
        s.host = "192.0.2.1";
        s.user = "u";
        s.password = "p";
        s.generation = g;
        return s;
    }

    @Test
    public void lo100HasNoRibclSessionAndNoCertificate() throws IOException {
        // la session LO100 s'ouvre sans connexion (console et web Digest) mais n'a pas de RIBCL
        IloSession lo = IloSessions.open(server(Generation.LO100), null);
        try {
            lo.ribcl("<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>");
            fail();
        } catch (IloException expected) {
            assertTrue(expected.getMessage().contains("LO100"));
        } finally {
            lo.close();
        }
        try {
            IloSessions.fetchCertificateSha256("192.0.2.1", Generation.LO100);
            fail();
        } catch (IloException expected) {
            assertTrue(expected.getMessage().contains("LO100"));
        }
    }

    @Test
    public void openNeedsHostAndGenerationAndOpensNoConnection() throws IOException {
        IloServer s = server(null);
        try {
            IloSessions.open(s, null);
            fail();
        } catch (IloException expected) {
            assertTrue(expected.getMessage().contains("Génération"));
        }
        s = server(Generation.ILO3);
        s.host = "";
        try {
            IloSessions.open(s, null);
            fail();
        } catch (IloException expected) {
            assertTrue(expected.getMessage().contains("Hôte"));
        }
        IloSession ok = IloSessions.open(server(Generation.ILO2), null);
        assertEquals(Generation.ILO2, ok.generation());
        ok.close();
        ok.close();
        try {
            ok.ribcl("<X/>");
            fail();
        } catch (IloException expected) {
            assertTrue(expected.getMessage().contains("fermée"));
        }
    }

    @Test
    public void missingConsoleClassIsReportedNotThrownAsLinkageError() {
        try {
            IloSessionImpl.loadFactory("eu.lerenard.ilo.core.kvm.absent.NoConsole");
            fail();
        } catch (IloException e) {
            assertEquals("console non disponible", e.getMessage());
        }
    }

    @Test
    public void consoleFactoryIsInstantiatedByReflection() throws IOException {
        assertSame(FakeFactory.class, IloSessionImpl.loadFactory(FakeFactory.class.getName()).getClass());
        try {
            IloSessionImpl.loadFactory(String.class.getName());
            fail();
        } catch (IloException e) {
            assertEquals("console non disponible", e.getMessage());
        }
    }
}
