package eu.lerenard.ilo.core.vmedia.lo100;

import static org.junit.Assert.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Faux BMC côté connexion de stockage : envoie l'initialisation puis des commandes SCSI dans le format relevé
 * dans {@code LIBM2-64.SO}, et vérifie la structure des paquets de réponse.
 */
final class BmcClient implements Closeable {
    /** Réponse à une commande. */
    static final class Reply {
        int status;
        byte[] data;
        int packets;
        int firstSeq;
    }

    final Socket socket;
    final DataInputStream in;
    final OutputStream out;
    private int expectedSeq;

    BmcClient(InetAddress host, int port) throws IOException {
        socket = new Socket(host, port);
        socket.setSoTimeout(10_000);
        in = new DataInputStream(socket.getInputStream());
        out = socket.getOutputStream();
    }

    static byte[] setup(int index, int type, String path) {
        byte[] b = new byte[Lo100StorageProtocol.SETUP_LENGTH];
        b[4] = (byte) index;
        b[5] = (byte) type;
        b[6] = (byte) path.length();
        byte[] p = path.getBytes(StandardCharsets.UTF_16LE);
        System.arraycopy(p, 0, b, 16, p.length);
        return b;
    }

    byte[] connect(int type, String path) throws IOException {
        out.write(setup(0, type, path));
        out.flush();
        byte[] r = new byte[16];
        in.readFully(r);
        return r;
    }

    static byte[] header(int cdbLen, int allocation, int dataOut, int flags) {
        byte[] h = new byte[Lo100StorageProtocol.HEADER_LENGTH];
        Lo100StorageProtocol.putLe32(h, 8, cdbLen);
        Lo100StorageProtocol.putLe32(h, 24, allocation);
        Lo100StorageProtocol.putLe32(h, 28, dataOut);
        h[63] = (byte) flags;
        return h;
    }

    /** Commande sans données sortantes. */
    Reply command(int allocation, int... cdb) throws IOException {
        sendCommand(allocation, 0, 0x04, cdb);
        return readReply();
    }

    void sendCommand(int allocation, int dataOut, int flags, int... cdb) throws IOException {
        byte[] c = new byte[cdb.length];
        for (int i = 0; i < c.length; i++) {
            c[i] = (byte) cdb[i];
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(header(c.length, allocation, dataOut, flags));
        o.write(c);
        out.write(o.toByteArray());
        out.flush();
    }

    void sendBusReset() throws IOException {
        byte[] h = header(0, 0, 0, 0x04);
        h[57] = (byte) 0xFF;
        out.write(h);
        out.flush();
    }

    /** Un paquet de données sortantes (en-tête de 64 octets puis les données). */
    void sendDataOut(byte[] data, boolean last) throws IOException {
        byte[] h = new byte[Lo100StorageProtocol.HEADER_LENGTH];
        Lo100StorageProtocol.putLe32(h, 8, data.length);
        h[62] = (byte) (last ? 1 : 0);
        out.write(h);
        out.write(data);
        out.flush();
    }

    /** Lit les paquets de données puis le paquet d'état, en vérifiant en-têtes et numéros de séquence. */
    Reply readReply() throws IOException {
        Reply r = new Reply();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        r.firstSeq = expectedSeq;
        byte[] h = new byte[Lo100StorageProtocol.HEADER_LENGTH];
        while (true) {
            in.readFully(h);
            int payload = Lo100StorageProtocol.le32(h, 8);
            assertEquals("séquence", expectedSeq++, Lo100StorageProtocol.le32(h, 12));
            int total = Lo100StorageProtocol.le32(h, 24);
            int type = h[58] & 0xFF;
            boolean last = (h[62] & 1) != 0;
            byte[] p = new byte[payload];
            in.readFully(p);
            r.packets++;
            if (type == Lo100StorageProtocol.PKT_DATA_IN) {
                data.write(p);
                if (payload > Lo100StorageProtocol.CHUNK) {
                    throw new AssertionError("paquet de " + payload + " octets");
                }
                if (last != (data.size() == total)) {
                    throw new AssertionError("drapeau « dernier » incohérent à " + data.size() + "/" + total);
                }
            } else if (type == Lo100StorageProtocol.PKT_STATUS) {
                assertEquals(1, payload);
                assertEquals("état : dernier paquet", true, last);
                assertEquals("octets de données annoncés dans l'état", total, data.size());
                r.status = p[0] & 0xFF;
                r.data = data.toByteArray();
                return r;
            } else {
                throw new AssertionError("type de paquet " + type);
            }
        }
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
