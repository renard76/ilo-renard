package eu.lerenard.ilo.core.tls;

import eu.lerenard.ilo.core.Generation;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import org.bouncycastle.tls.CertificateRequest;
import org.bouncycastle.tls.CipherSuite;
import org.bouncycastle.tls.DefaultTlsClient;
import org.bouncycastle.tls.ProtocolVersion;
import org.bouncycastle.tls.TlsAuthentication;
import org.bouncycastle.tls.TlsCredentials;
import org.bouncycastle.tls.TlsServerCertificate;
import org.bouncycastle.tls.crypto.TlsCertificate;
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto;

/**
 * Client TLS pour les iLO anciens : TLS 1.0 + AES128-SHA (iLO 2), TLS 1.1 + 3DES-SHA (iLO 3).
 * Le certificat est auto-signé : on ne le valide pas, on l'épingle (voir {@link CertificatePin}).
 */
final class LegacyTlsClient extends DefaultTlsClient {

    private final Generation generation;
    private final CertificatePin pin;
    private volatile ProtocolVersion negotiatedVersion;
    private volatile int negotiatedSuite;

    LegacyTlsClient(Generation generation, CertificatePin pin) {
        super(new BcTlsCrypto(new SecureRandom()));
        this.generation = generation;
        this.pin = pin;
    }

    @Override
    protected ProtocolVersion[] getSupportedVersions() {
        return generation == Generation.ILO2
                ? new ProtocolVersion[] {ProtocolVersion.TLSv10}
                : new ProtocolVersion[] {ProtocolVersion.TLSv11};
    }

    @Override
    protected int[] getSupportedCipherSuites() {
        return generation == Generation.ILO2
                ? new int[] {CipherSuite.TLS_RSA_WITH_AES_128_CBC_SHA}
                : new int[] {CipherSuite.TLS_RSA_WITH_3DES_EDE_CBC_SHA};
    }

    /** Ces firmwares n'implémentent pas la RFC 5746 : on accepte l'absence de renégociation sécurisée. */
    @Override
    public void notifySecureRenegotiation(boolean secureRenegotiation) {
    }

    @Override
    public void notifyServerVersion(ProtocolVersion serverVersion) throws IOException {
        super.notifyServerVersion(serverVersion);
        negotiatedVersion = serverVersion;
    }

    @Override
    public void notifySelectedCipherSuite(int selectedCipherSuite) {
        super.notifySelectedCipherSuite(selectedCipherSuite);
        negotiatedSuite = selectedCipherSuite;
    }

    String negotiatedVersionName() {
        ProtocolVersion v = negotiatedVersion;
        return v == null ? null : v.toString();
    }

    String negotiatedSuiteName() {
        switch (negotiatedSuite) {
            case CipherSuite.TLS_RSA_WITH_AES_128_CBC_SHA:
                return "TLS_RSA_WITH_AES_128_CBC_SHA";
            case CipherSuite.TLS_RSA_WITH_3DES_EDE_CBC_SHA:
                return "TLS_RSA_WITH_3DES_EDE_CBC_SHA";
            default:
                return "0x" + Integer.toHexString(negotiatedSuite);
        }
    }

    @Override
    public TlsAuthentication getAuthentication() {
        return new TlsAuthentication() {
            @Override
            public void notifyServerCertificate(TlsServerCertificate serverCertificate) throws IOException {
                TlsCertificate leaf = serverCertificate.getCertificate().getCertificateAt(0);
                try {
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(leaf.getEncoded());
                    StringBuilder sb = new StringBuilder(digest.length * 2);
                    for (byte b : digest) {
                        sb.append(String.format("%02x", b & 0xff));
                    }
                    pin.check(sb.toString());
                } catch (NoSuchAlgorithmException e) {
                    throw new IOException(e);
                }
            }

            @Override
            public TlsCredentials getClientCredentials(CertificateRequest certificateRequest) {
                return null;
            }
        };
    }
}
