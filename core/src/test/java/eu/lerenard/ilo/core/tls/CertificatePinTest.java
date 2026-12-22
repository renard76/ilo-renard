package eu.lerenard.ilo.core.tls;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import java.io.IOException;
import org.junit.Test;

public class CertificatePinTest {
    private static final String A = "aa".repeat(32);
    private static final String B = "bb".repeat(32);

    @Test
    public void trustOnceAcceptsAnythingAndRemembersTheFingerprint() throws IOException {
        CertificatePin p = CertificatePin.trustOnce();
        assertNull(p.observed());
        p.check(A.toUpperCase());
        assertEquals(A, p.observed());
        p.check(B);
        assertEquals(B, p.observed());
    }

    @Test
    public void strictAcceptsTheSameFingerprintInAnyCaseOrColonForm() throws IOException {
        String colons = A.replaceAll("(..)(?!$)", "$1:");
        CertificatePin.strict(colons).check(A);
        CertificatePin.strict(A.toUpperCase()).check(A);
    }

    @Test
    public void strictRejectsOtherFingerprintAndReportsBoth() {
        CertificatePin p = CertificatePin.strict(A);
        try {
            p.check(B);
            fail();
        } catch (CertificatePin.CertificateMismatchException e) {
            assertEquals(A, e.expected);
            assertEquals(B, e.observed);
            assertEquals(B, p.observed());
        } catch (IOException e) {
            fail(e.toString());
        }
    }
}
