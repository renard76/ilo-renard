package eu.lerenard.ilo.core.vmedia.lo100;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.Test;

public class Lo100StorageProtocolTest {
    @Test
    public void clientConnectHasTheLayoutOfTheAppletMessage() {
        byte[] m = Lo100StorageProtocol.clientConnect(new byte[] {(byte) 192, (byte) 168, 1, 50}, 5901, 11,
                "C:\\a.iso");
        assertEquals(1 + 32 + 1024, m.length);
        assertEquals((byte) 153, m[0]);
        // adresse IPv4 en queue du champ de 16 octets : 12 octets nuls puis l'adresse
        assertArrayEquals(new byte[12], Arrays.copyOfRange(m, 1, 13));
        assertArrayEquals(new byte[] {(byte) 192, (byte) 168, 1, 50}, Arrays.copyOfRange(m, 13, 17));
        assertEquals(0, m[17]); // index de partage 0
        assertEquals((byte) 0xFF, m[18]); // index de partage 1 : non défini
        assertEquals(5901, (m[19] & 0xFF) | (m[20] & 0xFF) << 8);
        assertEquals(8, m[21]); // longueur du chemin 0 en caractères
        assertEquals(0, m[22]);
        assertEquals(11, m[23]);
        assertEquals((byte) 0xFF, m[24]);
        assertEquals(1, m[25]); // IPv4
        assertEquals("C:\\a.iso", new String(m, 33, 16, StandardCharsets.UTF_16LE));
        assertArrayEquals(new byte[512 - 16], Arrays.copyOfRange(m, 33 + 16, 33 + 512));
        assertArrayEquals(new byte[512], Arrays.copyOfRange(m, 33 + 512, 33 + 1024));
    }

    @Test
    public void clientDisconnectIsCommandAndOneNullByte() {
        assertArrayEquals(new byte[] {(byte) 154, 0}, Lo100StorageProtocol.clientDisconnect());
    }

    @Test
    public void tooLongPathsAreRefused() {
        char[] c = new char[256];
        Arrays.fill(c, 'x');
        try {
            Lo100StorageProtocol.clientConnect(new byte[4], 1, 11, new String(c));
            fail();
        } catch (IllegalArgumentException expected) {
            // attendu
        }
    }

    @Test
    public void setupIsDecodedFromTheOffsetsOfTheNativeServer() {
        Lo100StorageProtocol.Setup s = Lo100StorageProtocol.parseSetup(BmcClient.setup(0, 11, "image ünï.iso"));
        assertEquals(0, s.shareIndex);
        assertEquals(11, s.shareType);
        assertEquals("image ünï.iso", s.path);
    }
}
