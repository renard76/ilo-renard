package eu.lerenard.ilo.core.kvm.ilo2;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.IloException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.Test;

public class Ilo2ConsoleParamsTest {
    static final String TOKEN = "215055a2f0f06c1d65e3f05a653e4194";

    /** Page de la forme réellement servie par /drc2fram.htm (valeurs fictives). */
    static String page(String info0, int port, boolean encrypted, boolean inUse) {
        StringBuilder sb = new StringBuilder();
        sb.append("<script>\ncurrentUser=\"someone\";\nsslport=\"443\";\n</script>\n<script>\n");
        sb.append("info1=\"LeifsFDIFieejf==\";\ninfo2=\"RqwiTjdRjkfeisPf\";\ninfo3=\"1\";\n");
        sb.append("info6=\"").append(port).append("\";\ninfomp=\"9300\";\ninfo7=30;\ninfo8=\"1\";\n");
        sb.append("info0=\"").append(info0).append("\";\nrcseize_timeout=\"0\";\n");
        if (inUse) {
            sb.append("rcseize_rcinuse=1;\n");
        }
        sb.append("</script>\n<script>\n");
        if (encrypted && !inUse) {
            sb.append("infoa=\"1\";\ninfob=\"0123456789ABCDEF0123456789ABCDEF\";\n");
            sb.append("infoc=\"FEDCBA9876543210FEDCBA9876543210\";\ninfod=\"4023106\";\n");
        } else {
            sb.append("infoa=\"").append(encrypted ? "1" : "0").append("\";\n");
        }
        sb.append("infom=1;\n</script>\n");
        sb.append("document.writeln(\"<PARAM NAME=\\\"INFO0\\\" VALUE=\\\"\"+info0+\"\\\">\");\n");
        return sb.toString();
    }

    static String ticketB64(char separator) {
        return Base64.getEncoder().encodeToString(("0x1" + separator + TOKEN).getBytes(StandardCharsets.ISO_8859_1));
    }

    @Test
    public void parsesEncryptedPageAndBuildsLoginString() throws Exception {
        Ilo2ConsoleParams p = Ilo2ConsoleParams.parse(page(ticketB64('\r'), 23, true, false));
        assertEquals(23, p.port);
        assertTrue(p.encrypted);
        assertFalse(p.inUse);
        assertTrue(p.info1Present);
        assertEquals(4023106, p.keyIndex);
        assertEquals(16, p.decryptSeed.length);
        assertEquals((byte) 0x01, p.decryptSeed[0]);
        assertEquals((byte) 0xEF, p.decryptSeed[15]);
        assertEquals((byte) 0xFE, p.encryptSeed[0]);
        assertEquals((byte) 0x10, p.encryptSeed[15]);
        byte[] expected = ("\u001b[7\u001b[9\u001b[4" + "0x1\r" + TOKEN + "\r").getBytes(StandardCharsets.ISO_8859_1);
        assertArrayEquals(expected, p.loginString());
    }

    @Test
    public void colonInTicketBecomesCarriageReturn() throws Exception {
        Ilo2ConsoleParams p = Ilo2ConsoleParams.parse(page(ticketB64(':'), 17000, true, false));
        assertEquals(17000, p.port);
        assertArrayEquals(("\u001b[7\u001b[9\u001b[4" + "0x1\r" + TOKEN + "\r").getBytes(StandardCharsets.ISO_8859_1),
                p.loginString());
    }

    @Test
    public void inUsePageHasNoKeys() throws Exception {
        Ilo2ConsoleParams p = Ilo2ConsoleParams.parse(page("", 23, true, true));
        assertTrue(p.inUse);
    }

    @Test
    public void unencryptedPageNeedsNoKeys() throws Exception {
        Ilo2ConsoleParams p = Ilo2ConsoleParams.parse(page(ticketB64('\r'), 23, false, false));
        assertFalse(p.encrypted);
    }

    @Test
    public void missingTicketIsAnError() {
        try {
            Ilo2ConsoleParams.parse("<html>rien</html>");
            fail();
        } catch (IloException expected) {
            assertTrue(expected.getMessage().contains("INFO0"));
        }
    }
}
