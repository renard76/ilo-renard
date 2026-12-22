package eu.lerenard.ilo.core.web;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Session web iLO 3 : {@code POST /json/login_session} renvoie {@code session_key} (et le cookie
 * {@code sessionKey}). La déconnexion exige le cookie : même URL, {@code {"method":"logout",…}}.
 */
public final class Ilo3Web implements WebSession {
    private static final String LOGIN_PATH = "/json/login_session";

    private final HttpWire.Opener opener;
    private final String host;
    private final String user;
    private final String password;
    private String key;

    public Ilo3Web(HttpWire.Opener opener, String host, String user, String password) {
        this.opener = opener;
        this.host = host;
        this.user = user;
        this.password = password;
    }

    /** Ouvre la session ; renvoie {@code this}. */
    public synchronized Ilo3Web login() throws IOException {
        if (key != null) {
            return this;
        }
        String json = "{\"method\":\"login\",\"user_login\":\"" + Json.escape(user) + "\",\"password\":\""
                + Json.escape(password) + "\"}";
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json");
        HttpWire.Response r = HttpWire.request(opener, "POST", host, LOGIN_PATH, h, json.getBytes(StandardCharsets.UTF_8));
        String k = r.status == 200 ? Json.string(r.text(), "session_key") : null;
        if (k == null || k.isEmpty()) {
            throw new IloException(Messages.t("core.web.ilo3.login_refused", String.valueOf(r.status)));
        }
        key = k;
        return this;
    }

    private Map<String, String> authHeaders() throws IOException {
        String c = cookieHeader();
        if (c == null) {
            throw new IloException(Messages.t("core.web.ilo3.closed"));
        }
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Cookie", c);
        return h;
    }

    @Override
    public HttpWire.Response get(String path) throws IOException {
        return HttpWire.get(opener, host, path, authHeaders());
    }

    @Override
    public HttpWire.Response post(String path, String contentType, byte[] body) throws IOException {
        Map<String, String> h = authHeaders();
        h.put("Content-Type", contentType);
        return HttpWire.request(opener, "POST", host, path, h, body);
    }

    /** {@code GET /json/rc_info} : ports et clés de la console distante. */
    public RcInfo rcInfo() throws IOException {
        return RcInfo.parse(getJson("/json/rc_info"));
    }

    /** {@code GET /json/overview} : JSON brut de la vue d'ensemble. */
    public String overview() throws IOException {
        return getJson("/json/overview");
    }

    private String getJson(String path) throws IOException {
        HttpWire.Response r = get(path);
        if (r.status != 200) {
            throw new IloException("HTTP " + r.status + " sur " + path);
        }
        return r.text();
    }

    @Override
    public synchronized String cookieHeader() {
        return key == null ? null : "sessionKey=" + key;
    }

    @Override
    public synchronized String sessionKey() {
        return key;
    }

    @Override
    public synchronized void close() {
        if (key == null) {
            return;
        }
        String k = key;
        key = null;
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json");
        h.put("Cookie", "sessionKey=" + k);
        String json = "{\"method\":\"logout\",\"session_key\":\"" + Json.escape(k) + "\"}";
        try {
            HttpWire.request(opener, "POST", host, LOGIN_PATH, h, json.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // la session expirera d'elle-même ; rien de plus à faire
        }
    }
}
