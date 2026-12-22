package eu.lerenard.ilo.core.ribcl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.IloException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class RibclTransportsTest {
    /** Socket factice : enregistre chaque écriture séparément, rejoue une réponse fixe. */
    private static final class FakeSocket extends Socket {
        final List<byte[]> writes = new ArrayList<>();
        private final byte[] reply;
        boolean closed;

        FakeSocket(String reply) {
            this.reply = reply.getBytes(StandardCharsets.ISO_8859_1);
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(reply);
        }

        @Override
        public OutputStream getOutputStream() {
            return new OutputStream() {
                private final ByteArrayOutputStream cur = new ByteArrayOutputStream();

                @Override
                public void write(int b) {
                    cur.write(b);
                }

                @Override
                public void write(byte[] b, int off, int len) {
                    cur.write(b, off, len);
                }

                @Override
                public void flush() {
                    if (cur.size() > 0) {
                        writes.add(cur.toByteArray());
                        cur.reset();
                    }
                }
            };
        }

        @Override
        public void setSoTimeout(int timeout) {
        }

        @Override
        public synchronized void close() {
            closed = true;
        }

        String written(int i) {
            return new String(writes.get(i), StandardCharsets.UTF_8);
        }
    }

    @Test
    public void rawTransportWritesHeaderAndBodySeparatelyWithoutTrailingNewline() throws IOException {
        FakeSocket s = new FakeSocket("<RIBCL VERSION=\"2.23\"/>\r\n<RIBCL VERSION=\"2.23\"><RESPONSE STATUS=\"0x0000\"/></RIBCL>");
        String body = "<RIBCL VERSION=\"2.0\"><LOGIN USER_LOGIN=\"u\" PASSWORD=\"p\"><X/></LOGIN></RIBCL>";
        String reply = new RawRibclTransport(() -> s).exchange(body);
        assertEquals(2, s.writes.size());
        assertEquals("<?xml version=\"1.0\"?>\r\n", s.written(0));
        assertEquals(body, s.written(1));
        assertTrue(s.closed);
        assertTrue(reply.contains("RESPONSE STATUS=\"0x0000\""));
    }

    @Test
    public void httpTransportPostsToRibclAndDecodesChunkedReply() throws IOException {
        String xml1 = "<RIBCL VERSION=\"2.23\"><RESPONSE STATUS=\"0x0000\" MESSAGE=\"No error\"/>";
        String xml2 = "</RIBCL>";
        // un segment est coupé au milieu d'un document : le décodage doit les recoller
        String reply = "HTTP/1.1 200 OK\r\nContent-Type: text/xml\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n"
                + Integer.toHexString(xml1.length()) + "\r\n" + xml1 + "\r\n"
                + Integer.toHexString(xml2.length()) + "\r\n" + xml2 + "\r\n0\r\n\r\n";
        FakeSocket s = new FakeSocket(reply);
        String body = "<RIBCL VERSION=\"2.0\"/>";
        String got = new HttpRibclTransport(() -> s, "10.0.0.1").exchange(body);
        assertEquals(xml1 + xml2, got);
        String req = s.written(0) + (s.writes.size() > 1 ? s.written(1) : "");
        assertTrue(req.startsWith("POST /ribcl HTTP/1.1\r\n"));
        assertTrue(req.contains("Host: 10.0.0.1\r\n"));
        assertTrue(req.endsWith("\r\n\r\n<?xml version=\"1.0\"?>\r\n" + body));
        assertTrue(req.contains("Content-Length: " + ("<?xml version=\"1.0\"?>\r\n" + body).length() + "\r\n"));
    }

    @Test
    public void httpTransportRejectsNon200() {
        FakeSocket s = new FakeSocket("HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\n\r\n");
        try {
            new HttpRibclTransport(() -> s, "h").exchange("<RIBCL/>");
            fail();
        } catch (IloException expected) {
            assertTrue(expected.getMessage().contains("500"));
        } catch (IOException e) {
            fail(e.toString());
        }
    }
}
