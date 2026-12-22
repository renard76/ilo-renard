package eu.lerenard.ilo.core.web;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Session web iLO 2. {@code GET /} renvoie {@code sessionkey} et {@code sessionindex} ; le cookie
 * {@code hp-iLO-Login=<index>:<b64 user>:<b64 mdp>:<clé>} sur {@code GET /index.htm} obtient le cookie
 * {@code hp-iLO-Session}. La réserve de sessions de l'iLO 2 est minuscule : toujours {@link #close()}
 * (qui appelle {@code /logout.htm}) dans un {@code finally}.
 */
public final class Ilo2Web implements WebSession {
    private static final Pattern KEY = Pattern.compile("sessionkey\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern INDEX = Pattern.compile("sessionindex\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern SESSION_COOKIE = Pattern.compile("(?i)^hp-iLO-Session=([^;\\s]+)");

    private final HttpWire.Opener opener;
    private final String host;
    private final String user;
    private final String password;
    private String session;
    private String key;

    public Ilo2Web(HttpWire.Opener opener, String host, String user, String password) {
        this.opener = opener;
        this.host = host;
        this.user = user;
        this.password = password;
    }

    /** Ouvre la session ; renvoie {@code this}. */
    public synchronized Ilo2Web login() throws IOException {
        if (session != null) {
            return this;
        }
        HttpWire.Response page = HttpWire.get(opener, host, "/", null);
        if (page.status != 200) {
            throw new IloException("HTTP " + page.status + " sur la page de connexion iLO 2");
        }
        String text = page.text();
        Matcher mk = KEY.matcher(text);
        Matcher mi = INDEX.matcher(text);
        if (!mk.find() || !mi.find()) {
            throw new IloException(Messages.t("core.web.ilo2.no_session_key"));
        }
        String sessionKey = mk.group(1);
        if (sessionKey.equals("NONEAVAILABLE")) {
            throw new IloException(Messages.t("core.web.ilo2.sessions_exhausted"));
        }
        Base64.Encoder b64 = Base64.getEncoder();
        String token = mi.group(1) + ":" + b64.encodeToString(user.getBytes(StandardCharsets.UTF_8)) + ":"
                + b64.encodeToString(password.getBytes(StandardCharsets.UTF_8)) + ":" + sessionKey;
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Cookie", "hp-iLO-Login=" + token);
        HttpWire.Response r = HttpWire.get(opener, host, "/index.htm", h);
        String value = null;
        List<String> cookies = r.headerAll("set-cookie");
        for (String c : cookies) {
            Matcher m = SESSION_COOKIE.matcher(c.trim());
            if (m.find()) {
                value = m.group(1);
            }
        }
        if (value == null) {
            throw new IloException(Messages.t("core.web.ilo2.login_refused"));
        }
        session = value;
        key = sessionKey;
        return this;
    }

    private Map<String, String> authHeaders() throws IOException {
        String c = cookieHeader();
        if (c == null) {
            throw new IloException(Messages.t("core.web.ilo2.closed"));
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

    @Override
    public synchronized String cookieHeader() {
        return session == null ? null : "hp-iLO-Session=" + session;
    }

    @Override
    public synchronized String sessionKey() {
        return key;
    }

    @Override
    public synchronized void close() {
        if (session == null) {
            return;
        }
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Cookie", "hp-iLO-Session=" + session);
        session = null;
        key = null;
        try {
            HttpWire.get(opener, host, "/logout.htm", h);
        } catch (IOException ignored) {
            // la session expirera d'elle-même ; rien de plus à faire
        }
    }
}
