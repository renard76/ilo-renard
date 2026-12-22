package eu.lerenard.ilo.core.web;

import eu.lerenard.ilo.core.ribcl.HttpWire;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/** Mini serveur HTTP en clair sur la boucle locale, une requête par connexion, pour les tests de sessions web. */
final class FakeHttpServer implements Closeable {
    static final class Request {
        final String method;
        final String path;
        final Map<String, String> headers = new LinkedHashMap<>();
        String body = "";

        Request(String method, String path) {
            this.method = method;
            this.path = path;
        }

        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }

    private final ServerSocket server;
    private final Function<Request, String> handler;
    final List<Request> requests = Collections.synchronizedList(new ArrayList<Request>());

    FakeHttpServer(Function<Request, String> handler) throws IOException {
        this.handler = handler;
        this.server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        Thread t = new Thread(this::loop, "fake-http");
        t.setDaemon(true);
        t.start();
    }

    HttpWire.Opener opener() {
        return () -> new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
    }

    static String ok(String body, String... extraHeaders) {
        StringBuilder b = new StringBuilder("HTTP/1.1 200 OK\r\n");
        for (String h : extraHeaders) {
            b.append(h).append("\r\n");
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        b.append("Content-Length: ").append(bytes.length).append("\r\nConnection: close\r\n\r\n").append(body);
        return b.toString();
    }

    static String status(int code, String body) {
        return "HTTP/1.1 " + code + " X\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body;
    }

    private void loop() {
        while (!server.isClosed()) {
            try (Socket s = server.accept()) {
                s.setSoTimeout(5000);
                Request r = read(s.getInputStream());
                requests.add(r);
                s.getOutputStream().write(handler.apply(r).getBytes(StandardCharsets.UTF_8));
                s.getOutputStream().flush();
            } catch (IOException e) {
                // serveur fermé ou client parti
            }
        }
    }

    private static Request read(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int state = 0;
        int c;
        while (state < 4 && (c = in.read()) >= 0) {
            head.write(c);
            state = (c == '\r' && (state == 0 || state == 2)) ? state + 1 : (c == '\n' && (state == 1 || state == 3)) ? state + 1 : 0;
        }
        String[] lines = new String(head.toByteArray(), StandardCharsets.ISO_8859_1).split("\r\n");
        String[] first = lines[0].split(" ");
        Request r = new Request(first[0], first[1]);
        for (int i = 1; i < lines.length; i++) {
            int k = lines[i].indexOf(':');
            if (k > 0) {
                r.headers.put(lines[i].substring(0, k).toLowerCase(Locale.ROOT), lines[i].substring(k + 1).trim());
            }
        }
        String cl = r.header("content-length");
        if (cl != null) {
            byte[] b = new byte[Integer.parseInt(cl)];
            int off = 0;
            while (off < b.length) {
                int n = in.read(b, off, b.length - off);
                if (n < 0) {
                    break;
                }
                off += n;
            }
            r.body = new String(b, 0, off, StandardCharsets.UTF_8);
        }
        return r;
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}
