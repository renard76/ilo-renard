package eu.lerenard.ilo.core;

import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.tls.CertificatePin;
import eu.lerenard.ilo.core.tls.LegacyTls;
import eu.lerenard.ilo.core.web.Ilo2Web;
import eu.lerenard.ilo.core.web.Ilo3Web;
import eu.lerenard.ilo.core.web.Lo100Web;
import eu.lerenard.ilo.core.web.WebSession;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

/** Implémentation d'{@link IloSessionContext} : primitives réseau d'un serveur (TLS hérité épinglé). */
final class IloContext implements IloSessionContext {
    static final int HTTPS_PORT = 443;
    static final int TIMEOUT_MS = 20_000;
    static final int LO100_HTTP_PORT = 80;

    private final IloServer server;
    private final Generation generation;
    private final CertificatePin pin;

    IloContext(IloServer server, Generation generation, CertificatePin pin) {
        this.server = server;
        this.generation = generation;
        this.pin = pin;
    }

    @Override
    public String host() {
        return server.host;
    }

    @Override
    public String user() {
        return server.user;
    }

    @Override
    public String password() {
        return server.password;
    }

    @Override
    public Generation generation() {
        return generation;
    }

    @Override
    public CertificatePin pin() {
        return pin;
    }

    @Override
    public Socket openTcp(int port, int timeoutMs) throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(server.host, port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            s.setTcpNoDelay(true);
        } catch (IOException e) {
            s.close();
            throw e;
        }
        return s;
    }

    @Override
    public Socket openTls(int port, int timeoutMs) throws IOException {
        if (!generation.isIlo()) {
            throw new IloException("Le LO100 n'a pas de TLS");
        }
        return LegacyTls.open(server.host, port, generation, timeoutMs, pin);
    }

    @Override
    public HttpWire.Opener httpsOpener() {
        return () -> openTls(HTTPS_PORT, TIMEOUT_MS);
    }

    @Override
    public WebSession newWebSession() throws IOException {
        if (generation == Generation.LO100) {
            return new Lo100Web(() -> openTcp(LO100_HTTP_PORT, TIMEOUT_MS), server.host, server.user, server.password);
        }
        if (generation == Generation.ILO2) {
            return new Ilo2Web(httpsOpener(), server.host, server.user, server.password).login();
        }
        return new Ilo3Web(httpsOpener(), server.host, server.user, server.password).login();
    }
}
