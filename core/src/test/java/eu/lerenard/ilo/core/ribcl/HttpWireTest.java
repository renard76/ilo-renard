package eu.lerenard.ilo.core.ribcl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class HttpWireTest {
    private static HttpWire.Response parse(String raw) throws IOException {
        return HttpWire.read(new ByteArrayInputStream(raw.getBytes(StandardCharsets.ISO_8859_1)), false);
    }

    @Test
    public void chunkedBodyIsDecodedBeforeAnalysis() throws IOException {
        HttpWire.Response r = parse("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
                + "5\r\n<A/>\n\r\n" + "6\r\n<B/>\r\n\r\n" + "0\r\n\r\n");
        assertEquals(200, r.status);
        assertEquals("<A/>\n<B/>\r\n", r.text());
    }

    @Test
    public void chunkedToleratesBlankLinesBetweenSegmentsAndExtensions() throws IOException {
        HttpWire.Response r = parse("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
                + "\r\n3;ext=1\r\nabc\r\n\r\n\r\n2\r\nde\r\n0\r\nX-Trailer: 1\r\n\r\n");
        assertEquals("abcde", r.text());
    }

    @Test
    public void chunkedWithHexSizes() throws IOException {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 26; i++) {
            big.append('x');
        }
        HttpWire.Response r = parse("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n1a\r\n" + big + "\r\n0\r\n\r\n");
        assertEquals(big.toString(), r.text());
    }

    @Test
    public void chunkedTruncatedIsAnError() {
        try {
            parse("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n10\r\nshort");
            fail("corps tronqué accepté");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("tronqué"));
        }
    }

    @Test
    public void contentLengthBodyAndRepeatedSetCookie() throws IOException {
        HttpWire.Response r = parse("HTTP/1.1 200 OK\r\nContent-Length: 4\r\nSet-Cookie: a=1\r\nset-cookie: b=2\r\n\r\nbodyEXTRA");
        assertEquals("body", r.text());
        assertEquals(2, r.headerAll("Set-Cookie").size());
        assertEquals("a=1", r.header("SET-COOKIE"));
        assertNull(r.header("x-absent"));
    }

    @Test
    public void bodyWithoutLengthIsReadUntilClose() throws IOException {
        HttpWire.Response r = parse("HTTP/1.0 200 OK\r\nConnection: close\r\n\r\nall of it");
        assertEquals("all of it", r.text());
    }

    @Test
    public void redirectHasNoBodyAssumption() throws IOException {
        HttpWire.Response r = parse("HTTP/1.1 303 See Other\r\nLocation: https://x/\r\nContent-Length: 0\r\n\r\n");
        assertEquals(303, r.status);
        assertEquals("https://x/", r.header("location"));
        assertEquals(0, r.body.length);
    }

    @Test
    public void garbageStatusLineIsRejected() {
        try {
            parse("<?xml version=\"1.0\"?>");
            fail();
        } catch (IOException expected) {
            assertTrue(expected.getMessage().startsWith("Réponse HTTP invalide"));
        }
    }
}
