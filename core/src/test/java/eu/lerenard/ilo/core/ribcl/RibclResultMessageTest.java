package eu.lerenard.ilo.core.ribcl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import org.junit.Test;

public class RibclResultMessageTest {

    /** Réponse réelle d'un iLO : le message d'erreur reprend un « < » brut de la ligne fautive. */
    @Test
    public void rawAngleBracketInMessageDoesNotBreakParsing() throws IOException {
        String raw = "<?xml version=\"1.0\"?>\r\n<RIBCL VERSION=\"2.22\">\r\n<RESPONSE\r\n    STATUS=\"0x0001\"\r\n"
                + "    MESSAGE='Syntax error: Line #3: syntax error near \"<\" in the line: \"<GET_X/>\"'\r\n    />\r\n</RIBCL>\r\n";
        RibclResult r = RibclResult.parse(raw);
        assertFalse(r.ok());
        assertEquals("0x0001", r.error().code);
        assertTrue(r.error().message, r.error().message.contains("near \"<\" in the line"));
    }

    @Test
    public void bareAmpersandInMessageIsKeptAndEntitiesAreNotDoubleEscaped() throws IOException {
        String raw = "<RIBCL VERSION=\"2.0\"><RESPONSE STATUS=\"0x0001\" MESSAGE='a & b &amp; c &lt; d'/></RIBCL>";
        RibclResult r = RibclResult.parse(raw);
        assertEquals("a & b & c < d", r.error().message);
    }
}
