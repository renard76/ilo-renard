package eu.lerenard.ilo.core.web;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.ribcl.HttpWire;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Session web du LO100 : HTTP clair sur le port 80, authentification HTTP Digest (RFC 2617/7616, MD5,
 * {@code qop=auth}). Il n'y a ni cookie ni session côté serveur : chaque requête porte son en-tête
 * {@code Authorization}. Le défi ({@code nonce}) est conservé et réutilisé avec un compteur {@code nc} croissant ;
 * sur un 401 (nonce périmé ou refusé) le défi reçu est adopté et la requête rejouée une fois.
 *
 * <p>{@link #kvmParams()} lit {@code /kvms.html} : la page embarque l'applet Java {@code MahoganyViewer} dont les
 * paramètres (notamment {@code httpdata}, jeton de 96 caractères hexadécimaux propre à chaque requête) servent à
 * l'ouverture de la console. Voir {@code docs/protocol-lo100.md}.
 */
public final class Lo100Web implements WebSession {
    private static final Pattern PARAM = Pattern.compile(
            "(?is)<PARAM\\s+NAME\\s*=\\s*\"([^\"]*)\"\\s+VALUE\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern AUTH_PARAM = Pattern.compile("([A-Za-z0-9_-]+)\\s*=\\s*(\"([^\"]*)\"|[^,\\s]*)");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Paramètres de l'applet {@code MahoganyViewer} de {@code kvms.html}. */
    public static final class KvmParams {
        /** {@code ipaddress} : adresse du BMC vue par l'applet. */
        public final String ipAddress;
        public final String userName;
        /** {@code httpdata} : jeton d'authentification de la console (propre à chaque requête de la page). */
        public final String httpData;
        /** {@code sessiontype} : {@code kvm} (TCP clair) ou {@code kvmssl}. */
        public final String sessionType;
        /** {@code NonSecure_KVMPort}. */
        public final int kvmPort;
        /** {@code port} : port du serveur de stockage local de l'applet (média virtuel). */
        public final int storagePort;

        KvmParams(String ipAddress, String userName, String httpData, String sessionType, int kvmPort, int storagePort) {
            this.ipAddress = ipAddress;
            this.userName = userName;
            this.httpData = httpData;
            this.sessionType = sessionType;
            this.kvmPort = kvmPort;
            this.storagePort = storagePort;
        }
    }

    private static final int RETRIES = 5;

    private final HttpWire.Opener opener;
    private final String host;
    private final String user;
    private final String password;

    /** Pause de base entre deux tentatives (multipliée par le numéro de la tentative) ; réglable par les tests. */
    long retryPauseMs = 1500;
    private Map<String, String> challenge;
    private int nc;
    private boolean closed;

    public Lo100Web(HttpWire.Opener opener, String host, String user, String password) {
        this.opener = opener;
        this.host = host;
        this.user = user;
        this.password = password;
    }

    @Override
    public synchronized HttpWire.Response get(String path) throws IOException {
        return request("GET", path, null, null);
    }

    @Override
    public synchronized HttpWire.Response post(String path, String contentType, byte[] body) throws IOException {
        return request("POST", path, contentType, body);
    }

    @Override
    public String cookieHeader() {
        return null;
    }

    @Override
    public String sessionKey() {
        return null;
    }

    @Override
    public synchronized void close() {
        closed = true;
        challenge = null;
    }

    private HttpWire.Response request(String method, String path, String contentType, byte[] body)
            throws IOException {
        if (closed) {
            throw new IloException(Messages.t("core.web.lo100.closed"));
        }
        HttpWire.Response r = send(method, path, contentType, body);
        if (r.status != 401) {
            return r;
        }
        Map<String, String> fresh = parseChallenge(r);
        if (fresh == null) {
            return r;
        }
        challenge = fresh;
        nc = 0;
        return send(method, path, contentType, body);
    }

    private HttpWire.Response send(String method, String path, String contentType, byte[] body) throws IOException {
        Map<String, String> h = new LinkedHashMap<>();
        if (contentType != null) {
            h.put("Content-Type", contentType);
        }
        if (challenge != null) {
            h.put("Authorization", authorization(method, path));
        }
        return withRetry(method, path, h, body);
    }

    /**
     * Le serveur HTTP du BMC n'a que très peu de connexions : juste après la fermeture d'une console, ou en rafale,
     * il referme la connexion sans répondre (observé en direct). Les requêtes {@code GET} (idempotentes) sont
     * rejouées avec une pause croissante ; {@code POST} jamais.
     */
    private HttpWire.Response withRetry(String method, String path, Map<String, String> h, byte[] body)
            throws IOException {
        int attempts = "GET".equals(method) ? RETRIES : 1;
        IOException last = null;
        for (int i = 0; i < attempts; i++) {
            if (i > 0) {
                try {
                    Thread.sleep(retryPauseMs * i);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(Messages.t("core.web.interrupted"), e);
                }
            }
            try {
                return HttpWire.request(opener, method, host, path, h, body);
            } catch (IOException e) {
                last = e;
            }
        }
        throw last;
    }

    /** En-tête {@code Authorization} de la requête suivante. */
    private String authorization(String method, String uri) throws IOException {
        String realm = challenge.get("realm");
        String nonce = challenge.get("nonce");
        String opaque = challenge.get("opaque");
        String algorithm = challenge.get("algorithm");
        boolean sess = algorithm != null && algorithm.toLowerCase(Locale.ROOT).startsWith("md5-sess");
        String qop = null;
        String offered = challenge.get("qop");
        if (offered != null) {
            for (String q : offered.split(",")) {
                if (q.trim().equalsIgnoreCase("auth")) {
                    qop = "auth";
                }
            }
            if (qop == null) {
                throw new IloException(Messages.t("core.web.digest_qop"));
            }
        }
        nc++;
        String ncText = String.format(Locale.ROOT, "%08x", nc);
        byte[] cn = new byte[8];
        RANDOM.nextBytes(cn);
        String cnonce = hex(cn);
        String response = digestResponse(user, password, realm, method, uri, nonce, ncText, cnonce, qop, sess);
        StringBuilder b = new StringBuilder("Digest username=\"").append(user).append("\", realm=\"").append(realm)
                .append("\", nonce=\"").append(nonce).append("\", uri=\"").append(uri).append("\"");
        if (algorithm != null) {
            b.append(", algorithm=").append(algorithm);
        }
        if (qop != null) {
            b.append(", qop=").append(qop).append(", nc=").append(ncText).append(", cnonce=\"").append(cnonce)
                    .append("\"");
        }
        b.append(", response=\"").append(response).append("\"");
        if (opaque != null) {
            b.append(", opaque=\"").append(opaque).append("\"");
        }
        return b.toString();
    }

    /** Valeur {@code response} d'un en-tête Digest (RFC 2617 §3.2.2) ; {@code qop} null : forme RFC 2069. */
    static String digestResponse(String user, String password, String realm, String method, String uri, String nonce,
            String nc, String cnonce, String qop, boolean md5Sess) throws IOException {
        String ha1 = md5(user + ":" + realm + ":" + password);
        if (md5Sess) {
            ha1 = md5(ha1 + ":" + nonce + ":" + cnonce);
        }
        String ha2 = md5(method + ":" + uri);
        return qop != null
                ? md5(ha1 + ":" + nonce + ":" + nc + ":" + cnonce + ":" + qop + ":" + ha2)
                : md5(ha1 + ":" + nonce + ":" + ha2);
    }

    /** Paramètres du premier défi Digest d'une réponse 401, noms en minuscules, ou null. */
    static Map<String, String> parseChallenge(HttpWire.Response r) {
        for (String v : r.headerAll("www-authenticate")) {
            String t = v.trim();
            if (!t.regionMatches(true, 0, "Digest", 0, 6)) {
                continue;
            }
            Map<String, String> m = new LinkedHashMap<>();
            Matcher mt = AUTH_PARAM.matcher(t.substring(6));
            while (mt.find()) {
                String val = mt.group(3) != null ? mt.group(3) : mt.group(2);
                m.put(mt.group(1).toLowerCase(Locale.ROOT), val);
            }
            if (m.containsKey("nonce") && m.containsKey("realm")) {
                return m;
            }
        }
        return null;
    }

    /**
     * {@code GET /kvms.html} et extraction des paramètres de l'applet. Chaque appel renvoie un nouveau jeton
     * {@code httpdata}.
     */
    public KvmParams kvmParams() throws IOException {
        HttpWire.Response r = get("/kvms.html");
        if (r.status == 401) {
            throw new IloException(Messages.t("core.web.lo100.auth_refused"));
        }
        if (r.status != 200) {
            throw new IloException("kvms.html : HTTP " + r.status);
        }
        return parseKvmParams(r.text());
    }

    static KvmParams parseKvmParams(String html) throws IOException {
        Map<String, String> p = new LinkedHashMap<>();
        Matcher m = PARAM.matcher(html);
        while (m.find()) {
            String k = m.group(1).trim().toLowerCase(Locale.ROOT);
            if (!p.containsKey(k)) {
                p.put(k, m.group(2).trim());
            }
        }
        String token = p.get("httpdata");
        if (token == null || token.isEmpty()) {
            throw new IloException("kvms.html ne contient pas de console (licence « Advanced » absente ?)");
        }
        String user = p.get("username");
        if (user == null) {
            throw new IloException("kvms.html : nom d'utilisateur de la console absent");
        }
        return new KvmParams(p.get("ipaddress"), user, token, p.getOrDefault("sessiontype", "kvm"),
                intParam(p.get("nonsecure_kvmport"), 80), intParam(p.get("port"), 5901));
    }

    private static int intParam(String v, int def) {
        if (v == null) {
            return def;
        }
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static String md5(String s) throws IOException {
        try {
            return hex(MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.ISO_8859_1)));
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("MD5 indisponible", e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            sb.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        }
        return sb.toString();
    }
}
