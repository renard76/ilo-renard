package eu.lerenard.ilo.core.tls;

import eu.lerenard.ilo.core.Generation;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import org.bouncycastle.tls.TlsClientProtocol;

/** Ouvre une connexion TLS vers un iLO 2 ou 3 avec les paramètres hérités qu'ils exigent. */
public final class LegacyTls {
    private LegacyTls() {
    }

    /** Résultat détaillé de la poignée de main (utile aux tests et au diagnostic). */
    public static final class Connection {
        public final Socket socket;
        public final String protocol;
        public final String cipherSuite;

        Connection(Socket socket, String protocol, String cipherSuite) {
            this.socket = socket;
            this.protocol = protocol;
            this.cipherSuite = cipherSuite;
        }
    }

    public static Socket open(String host, int port, Generation gen, int timeoutMs, CertificatePin pin)
            throws IOException {
        return connect(host, port, gen, timeoutMs, pin).socket;
    }

    public static Connection connect(String host, int port, Generation gen, int timeoutMs, CertificatePin pin)
            throws IOException {
        Socket raw = new Socket();
        try {
            raw.connect(new InetSocketAddress(host, port), timeoutMs);
            raw.setSoTimeout(timeoutMs);
            raw.setTcpNoDelay(true);
            TlsClientProtocol protocol = new TlsClientProtocol(raw.getInputStream(), raw.getOutputStream());
            // Pas de fractionnement 1/n-1 (mode 1 = ADS_MODE_0_N) : l'iLO 2 lit enregistrement par
            // enregistrement et rejette le "<" isolé que BouncyCastle envoie par défaut en TLS 1.0/CBC.
            protocol.setAppDataSplitMode(1);
            LegacyTlsClient client = new LegacyTlsClient(gen, pin);
            protocol.connect(client);
            return new Connection(
                    new TlsSocket(raw, protocol), client.negotiatedVersionName(), client.negotiatedSuiteName());
        } catch (IOException | RuntimeException e) {
            try {
                raw.close();
            } catch (IOException ignored) {
                // la cause d'origine prime
            }
            throw e;
        }
    }

    /** Socket dont les flux sont ceux du protocole TLS ; {@code close()} envoie close_notify puis ferme. */
    static final class TlsSocket extends Socket {
        private final Socket raw;
        private final TlsClientProtocol protocol;
        private final InputStream in;
        private final OutputStream out;

        TlsSocket(Socket raw, TlsClientProtocol protocol) {
            this.raw = raw;
            this.protocol = protocol;
            this.in = new EofTolerantInput(protocol.getInputStream());
            this.out = protocol.getOutputStream();
        }

        @Override
        public InputStream getInputStream() {
            return in;
        }

        @Override
        public OutputStream getOutputStream() {
            return out;
        }

        @Override
        public synchronized void close() throws IOException {
            try {
                protocol.close();
            } catch (IOException ignored) {
                // le pair a pu fermer avant nous
            } finally {
                raw.close();
            }
        }

        @Override
        public boolean isClosed() {
            return raw.isClosed();
        }

        @Override
        public boolean isConnected() {
            return raw.isConnected();
        }

        @Override
        public synchronized void setSoTimeout(int timeout) throws java.net.SocketException {
            raw.setSoTimeout(timeout);
        }

        @Override
        public synchronized int getSoTimeout() throws java.net.SocketException {
            return raw.getSoTimeout();
        }

        @Override
        public java.net.InetAddress getInetAddress() {
            return raw.getInetAddress();
        }

        @Override
        public int getPort() {
            return raw.getPort();
        }

        @Override
        public void setTcpNoDelay(boolean on) throws java.net.SocketException {
            raw.setTcpNoDelay(on);
        }

        @Override
        public void shutdownOutput() throws IOException {
            protocol.close();
        }
    }
}

/** Les iLO ferment souvent la socket TCP sans close_notify : on le traite comme une fin de flux normale. */
final class EofTolerantInput extends InputStream {
    private final InputStream in;

    EofTolerantInput(InputStream in) {
        this.in = in;
    }

    @Override
    public int read() throws IOException {
        try {
            return in.read();
        } catch (org.bouncycastle.tls.TlsNoCloseNotifyException e) {
            return -1;
        }
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        try {
            return in.read(b, off, len);
        } catch (org.bouncycastle.tls.TlsNoCloseNotifyException e) {
            return -1;
        }
    }

    @Override
    public int available() throws IOException {
        return in.available();
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
