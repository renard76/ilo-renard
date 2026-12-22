package eu.lerenard.ilo.core.ribcl;

import eu.lerenard.ilo.core.i18n.Messages;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * HTTP/1.1 minimal : une requête par connexion ({@code Connection: close}), corps {@code Content-Length},
 * {@code chunked} ou lu jusqu'à la fermeture. Sans dépendance à {@code HttpsURLConnection}.
 */
public final class HttpWire {
    private HttpWire() {
    }

    /** Fabrique de sockets (claire ou TLS hérité). */
    public interface Opener {
        Socket open() throws IOException;
    }

    public static final class Response {
        public final int status;
        /** En-têtes en minuscules ; une entrée par occurrence (Set-Cookie peut en avoir plusieurs). */
        public final Map<String, List<String>> headers;
        public final byte[] body;

        Response(int status, Map<String, List<String>> headers, byte[] body) {
            this.status = status;
            this.headers = headers;
            this.body = body;
        }

        public String header(String name) {
            List<String> l = headers.get(name.toLowerCase(Locale.ROOT));
            return l == null || l.isEmpty() ? null : l.get(0);
        }

        public List<String> headerAll(String name) {
            List<String> l = headers.get(name.toLowerCase(Locale.ROOT));
            return l == null ? new ArrayList<String>() : l;
        }

        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    public static Response request(
            Opener opener, String method, String host, String path, Map<String, String> headers, byte[] body)
            throws IOException {
        try (Socket s = opener.open()) {
            OutputStream out = s.getOutputStream();
            StringBuilder req = new StringBuilder();
            req.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(host).append("\r\n");
            req.append("Connection: close\r\n");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    req.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
                }
            }
            if (body != null) {
                req.append("Content-Length: ").append(body.length).append("\r\n");
            }
            req.append("\r\n");
            out.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
            if (body != null) {
                out.write(body);
            }
            out.flush();
            return read(s.getInputStream(), "HEAD".equals(method));
        }
    }

    public static Response get(Opener opener, String host, String path, Map<String, String> headers)
            throws IOException {
        return request(opener, "GET", host, path, headers, null);
    }

    static Response read(InputStream in, boolean headOnly) throws IOException {
        String statusLine = readLine(in);
        if (statusLine == null || !statusLine.startsWith("HTTP/")) {
            throw new IOException(Messages.t("core.http.invalid_response", statusLine));
        }
        String[] parts = statusLine.split(" ", 3);
        int status = Integer.parseInt(parts[1].trim());
        Map<String, List<String>> headers = new LinkedHashMap<>();
        String line;
        while ((line = readLine(in)) != null && !line.isEmpty()) {
            int c = line.indexOf(':');
            if (c <= 0) {
                continue;
            }
            String k = line.substring(0, c).trim().toLowerCase(Locale.ROOT);
            String v = line.substring(c + 1).trim();
            List<String> l = headers.get(k);
            if (l == null) {
                l = new ArrayList<>();
                headers.put(k, l);
            }
            l.add(v);
        }
        byte[] body;
        List<String> te = headers.get("transfer-encoding");
        List<String> cl = headers.get("content-length");
        if (headOnly || status == 204 || status == 304 || (status >= 100 && status < 200)) {
            body = new byte[0];
        } else if (te != null && te.get(0).toLowerCase(Locale.ROOT).contains("chunked")) {
            body = readChunked(in);
        } else if (cl != null) {
            body = readFixed(in, Integer.parseInt(cl.get(0).trim()));
        } else {
            body = readAll(in);
        }
        return new Response(status, headers, body);
    }

    /** Corps chunked, tolérant aux lignes vides entre les segments et aux extensions de taille. */
    static byte[] readChunked(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in);
            while (sizeLine != null && sizeLine.trim().isEmpty()) {
                sizeLine = readLine(in);
            }
            if (sizeLine == null) {
                break;
            }
            int semi = sizeLine.indexOf(';');
            String hex = (semi >= 0 ? sizeLine.substring(0, semi) : sizeLine).trim();
            int size;
            try {
                size = Integer.parseInt(hex, 16);
            } catch (NumberFormatException e) {
                throw new IOException("Taille de segment HTTP invalide : " + hex);
            }
            if (size == 0) {
                while (true) {
                    String trailer = readLine(in);
                    if (trailer == null || trailer.isEmpty()) {
                        break;
                    }
                }
                break;
            }
            byte[] chunk = readFixed(in, size);
            out.write(chunk);
        }
        return out.toByteArray();
    }

    private static byte[] readFixed(InputStream in, int len) throws IOException {
        byte[] b = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(b, off, len - off);
            if (n < 0) {
                throw new IOException(Messages.t("core.http.truncated", String.valueOf(off), String.valueOf(len)));
            }
            off += n;
        }
        return b;
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        boolean any = false;
        while ((c = in.read()) >= 0) {
            any = true;
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                b.write(c);
            }
        }
        if (!any) {
            return null;
        }
        return new String(b.toByteArray(), StandardCharsets.ISO_8859_1);
    }
}
