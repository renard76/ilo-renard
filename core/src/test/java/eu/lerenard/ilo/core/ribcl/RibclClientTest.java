package eu.lerenard.ilo.core.ribcl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.IloException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class RibclClientTest {
    private static final class Fake implements RibclTransport {
        final List<String> sent = new ArrayList<>();
        String reply;
        IOException failure;

        @Override
        public String exchange(String ribclBody) throws IOException {
            sent.add(ribclBody);
            if (failure != null) {
                throw failure;
            }
            return reply;
        }
    }

    @Test
    public void escapeCoversTheFiveXmlCharacters() {
        assertEquals("a&amp;b&lt;c&gt;d&quot;e&apos;f", RibclClient.escape("a&b<c>d\"e'f"));
        assertEquals("plain", RibclClient.escape("plain"));
        assertEquals("&amp;lt;", RibclClient.escape("&lt;"));
    }

    @Test
    public void envelopeEscapesCredentialsAndWrapsBlock() {
        RibclClient c = new RibclClient(new Fake(), "us\"er", "p&w<>'");
        String block = "<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>";
        assertEquals("<RIBCL VERSION=\"2.0\"><LOGIN USER_LOGIN=\"us&quot;er\" PASSWORD=\"p&amp;w&lt;&gt;&apos;\">"
                + block + "</LOGIN></RIBCL>", c.envelope(block));
    }

    @Test
    public void envelopeHasNoTrailingNewline() {
        String e = new RibclClient(new Fake(), "u", "p").envelope("<X/>");
        assertTrue(e.endsWith("</RIBCL>"));
    }

    @Test
    public void concatenatedDocumentsAreMergedAndStatusesCollected() throws IOException {
        Fake f = new Fake();
        f.reply = "<?xml version=\"1.0\"?>\r\n<RIBCL VERSION=\"2.23\"/>\r\n"
                + "<?xml version=\"1.0\"?>\r\n<RIBCL VERSION=\"2.23\">\r\n<RESPONSE STATUS=\"0x0000\" MESSAGE=\"No error\"/>\r\n"
                + "<GET_FW_VERSION FIRMWARE_VERSION=\"2.33\" MANAGEMENT_PROCESSOR=\"iLO2\"/>\r\n</RIBCL>\r\n"
                + "<?xml version=\"1.0\"?>\r\n<RIBCL VERSION=\"2.23\"><RESPONSE STATUS=\"0x0000\" MESSAGE=\"No error\"/></RIBCL>";
        RibclResult r = new RibclClient(f, "u", "p").call("<RIB_INFO MODE=\"read\"><GET_FW_VERSION/></RIB_INFO>");
        assertTrue(r.ok());
        assertNull(r.error());
        assertEquals(2, r.statuses().size());
        assertEquals("2.33", r.first("GET_FW_VERSION").getAttribute("FIRMWARE_VERSION"));
        assertEquals(1, f.sent.size());
    }

    @Test
    public void firstNonZeroStatusIsTheError() throws IOException {
        Fake f = new Fake();
        f.reply = "<RIBCL VERSION=\"2.23\"><RESPONSE STATUS=\"0x0000\" MESSAGE=\"No error\"/></RIBCL>"
                + "<RIBCL VERSION=\"2.23\"><RESPONSE STATUS=\"0x003C\" MESSAGE=\"Feature not supported.\"/></RIBCL>"
                + "<RIBCL VERSION=\"2.23\"><RESPONSE STATUS=\"0x0001\" MESSAGE=\"Syntax error\"/></RIBCL>";
        RibclResult r = new RibclClient(f, "u", "p").call("<X/>");
        assertFalse(r.ok());
        RibclResult.Status e = r.error();
        assertNotNull(e);
        assertEquals("0x003C", e.code);
        assertEquals("Feature not supported.", e.message);
    }

    @Test
    public void transportIoFailureBecomesIloExceptionWithCause() {
        Fake f = new Fake();
        f.failure = new java.net.SocketTimeoutException("lecture");
        try {
            new RibclClient(f, "u", "p").call("<X/>");
            fail();
        } catch (IloException e) {
            assertTrue(e.getCause() instanceof java.net.SocketTimeoutException);
        } catch (IOException e) {
            fail("attendu IloException : " + e);
        }
    }

    @Test
    public void unreadableResponseIsAnError() {
        Fake f = new Fake();
        f.reply = "<RIBCL><RESPONSE STATUS=";
        try {
            new RibclClient(f, "u", "p").call("<X/>");
            fail();
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("illisible"));
        }
    }
}
