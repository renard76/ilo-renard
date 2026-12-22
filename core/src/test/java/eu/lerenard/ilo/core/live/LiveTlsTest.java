package eu.lerenard.ilo.core.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloSessions;
import eu.lerenard.ilo.core.tls.CertificatePin;
import eu.lerenard.ilo.core.tls.LegacyTls;
import java.io.IOException;
import org.junit.Test;

public class LiveTlsTest extends LiveBase {
    private static LegacyTls.Connection connect(Generation g, CertificatePin pin) throws IOException {
        return LegacyTls.connect(LiveSupport.host(g), 443, g, 20_000, pin);
    }

    @Test
    public void ilo2NegotiatesTls10WithAes128Sha() throws IOException {
        CertificatePin pin = CertificatePin.trustOnce();
        LegacyTls.Connection c = connect(Generation.ILO2, pin);
        try {
            System.out.println("iLO 2 : " + c.protocol + " / " + c.cipherSuite);
            assertEquals("TLS 1.0", c.protocol);
            assertEquals("TLS_RSA_WITH_AES_128_CBC_SHA", c.cipherSuite);
        } finally {
            c.socket.close();
        }
        assertTrue(pin.observed().matches("[0-9a-f]{64}"));
    }

    @Test
    public void ilo3NegotiatesTls11With3DesSha() throws IOException {
        CertificatePin pin = CertificatePin.trustOnce();
        LegacyTls.Connection c = connect(Generation.ILO3, pin);
        try {
            System.out.println("iLO 3 : " + c.protocol + " / " + c.cipherSuite);
            assertEquals("TLS 1.1", c.protocol);
            assertEquals("TLS_RSA_WITH_3DES_EDE_CBC_SHA", c.cipherSuite);
        } finally {
            c.socket.close();
        }
        assertTrue(pin.observed().matches("[0-9a-f]{64}"));
    }

    @Test
    public void pinnedFingerprintIsEnforcedOnBothGenerations() throws IOException {
        for (Generation g : Generation.ilos()) {
            String fp = IloSessions.fetchCertificateSha256(LiveSupport.host(g), g);
            assertNotNull(fp);
            connect(g, CertificatePin.strict(fp)).socket.close();
            String wrong = "00".repeat(32);
            try {
                connect(g, CertificatePin.strict(wrong)).socket.close();
                fail(g + " : une empreinte différente doit être refusée");
            } catch (IOException e) {
                Throwable t = e;
                while (t != null && !(t instanceof CertificatePin.CertificateMismatchException)) {
                    t = t.getCause();
                }
                assertNotNull(g + " : cause attendue CertificateMismatchException, reçu " + e, t);
                assertEquals(fp, ((CertificatePin.CertificateMismatchException) t).observed);
            }
        }
    }
}
