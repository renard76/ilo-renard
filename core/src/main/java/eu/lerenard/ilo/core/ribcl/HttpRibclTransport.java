package eu.lerenard.ilo.core.ribcl;

import eu.lerenard.ilo.core.IloException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Transport iLO 3 : {@code POST /ribcl}, réponse HTTP chunked décodée avant analyse. */
public final class HttpRibclTransport implements RibclTransport {
    private final HttpWire.Opener opener;
    private final String host;

    public HttpRibclTransport(HttpWire.Opener opener, String host) {
        this.opener = opener;
        this.host = host;
    }

    @Override
    public String exchange(String ribclBody) throws IOException {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "text/xml");
        byte[] body = ("<?xml version=\"1.0\"?>\r\n" + ribclBody).getBytes(StandardCharsets.UTF_8);
        HttpWire.Response r = HttpWire.request(opener, "POST", host, "/ribcl", h, body);
        if (r.status != 200) {
            throw new IloException("HTTP " + r.status + " sur /ribcl");
        }
        return r.text();
    }
}
