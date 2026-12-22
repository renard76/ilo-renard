package eu.lerenard.ilo.core.vmedia.lo100;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.vmedia.ChannelImageSource;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Faux BMC : rejoue des commandes SCSI sur une ISO de 2 Mo créée par le test et vérifie octet pour octet. */
public class Lo100StorageServerTest {
    private static final int IMAGE_BYTES = 2 * 1024 * 1024;

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private byte[] image;
    private Lo100StorageServer server;
    private BmcClient bmc;
    private final List<String> events = new CopyOnWriteArrayList<>();
    private final List<Long> progress = new CopyOnWriteArrayList<>();

    @Before
    public void setUp() throws Exception {
        image = TestIso.build(IMAGE_BYTES);
        start(image);
    }

    private void start(byte[] content) throws Exception {
        Path f = tmp.newFile().toPath();
        Files.write(f, content);
        FileChannel ch = FileChannel.open(f, StandardOpenOption.READ);
        server = new Lo100StorageServer(new ServerSocket(0, 8, InetAddress.getLoopbackAddress()),
                InetAddress.getLoopbackAddress(),
                new ChannelImageSource(ch), new Lo100StorageServer.Listener() {
                    @Override
                    public void onBmcConnected(String path) {
                        events.add("connected:" + path);
                    }

                    @Override
                    public void onProgress(long bytesRead) {
                        progress.add(bytesRead);
                    }

                    @Override
                    public void onBmcDisconnected(String reasonOrNull) {
                        events.add("disconnected:" + reasonOrNull);
                    }
                }, null);
        server.start();
        bmc = new BmcClient(InetAddress.getLoopbackAddress(), server.port());
    }

    @After
    public void tearDown() throws Exception {
        bmc.close();
        server.close();
    }

    private byte[] connect() throws IOException {
        return bmc.connect(Lo100StorageProtocol.TYPE_CD_ISO_IMAGE, "C:\\isos\\test.iso");
    }

    @Test
    public void doesNotServeAnImageToAnotherPeer() throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        InetAddress bmcAddress = InetAddress.getByAddress(new byte[] {(byte) 192, 0, 2, 1});
        try (Lo100StorageServer restricted = new Lo100StorageServer(new ServerSocket(0, 8, local),
                bmcAddress, null, null, null)) {
            restricted.start();
            try (Socket client = new Socket(local, restricted.port())) {
                client.setSoTimeout(2000);
                assertEquals(-1, client.getInputStream().read());
            }
        }
    }

    @Test
    public void setupIsAnsweredWithTheNativeSixteenBytes() throws Exception {
        assertArrayEquals(new byte[] {0, 1, 0, 1, 0, 0x10, 0, 0, 0x2b, 0x10, 0x22, 0x22, 6, 0, 0, 0}, connect());
        waitFor("connected:C:\\isos\\test.iso");
    }

    @Test
    public void testUnitReadyIsGoodWithoutData() throws Exception {
        connect();
        BmcClient.Reply r = bmc.command(0, 0, 0, 0, 0, 0, 0);
        assertEquals(0, r.status);
        assertEquals(0, r.data.length);
        assertEquals(1, r.packets);
    }

    @Test
    public void inquiryIdentifiesTheVirtualCdrom() throws Exception {
        connect();
        BmcClient.Reply r = bmc.command(36, 0x12, 0, 0, 0, 36, 0);
        assertEquals(0, r.status);
        assertEquals(36, r.data.length);
        assertEquals(0x05, r.data[0]);
        assertEquals(0x1F, r.data[4]);
        assertEquals("SEngines", new String(r.data, 8, 8, StandardCharsets.US_ASCII));
        assertEquals("Remote Iso CDROM", new String(r.data, 16, 16, StandardCharsets.US_ASCII));
        assertEquals("2.04", new String(r.data, 32, 4, StandardCharsets.US_ASCII));
    }

    @Test
    public void readCapacityReportsLastLbaAndSectorSize() throws Exception {
        connect();
        BmcClient.Reply r = bmc.command(8, 0x25, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        assertArrayEquals(new byte[] {0, 0, 3, (byte) 0xFF, 0, 0, 8, 0}, r.data);
    }

    @Test
    public void readTenReturnsTheImageBytesInChunksOfFourKilobytes() throws Exception {
        connect();
        // 5 secteurs depuis le LBA 3 : 10240 octets = 4096 + 4096 + 2048
        BmcClient.Reply r = bmc.command(5 * 2048, 0x28, 0, 0, 0, 0, 3, 0, 0, 5, 0);
        assertEquals(0, r.status);
        assertArrayEquals(Arrays.copyOfRange(image, 3 * 2048, 8 * 2048), r.data);
        assertEquals(3 + 1, r.packets);
        assertEquals(5 * 2048, server.bytesRead());
        assertEquals(1, server.commands());
        assertEquals(Long.valueOf(5 * 2048), progress.get(progress.size() - 1));
    }

    @Test
    public void readsTheWholeBufferOfTheNativeServerAndTheIsoVolumeDescriptor() throws Exception {
        connect();
        BmcClient.Reply big = bmc.command(96 * 2048, 0x28, 0, 0, 0, 0, 0, 0, 0, 96, 0);
        assertArrayEquals(Arrays.copyOfRange(image, 0, 96 * 2048), big.data);
        assertEquals(48 + 1, big.packets);
        BmcClient.Reply pvd = bmc.command(2048, 0x28, 0, 0, 0, 0, 16, 0, 0, 1, 0);
        assertEquals(1, pvd.data[0]);
        assertEquals("CD001", new String(pvd.data, 1, 5, StandardCharsets.US_ASCII));
        assertEquals(TestIso.VOLUME_ID, new String(pvd.data, 40, TestIso.VOLUME_ID.length(), StandardCharsets.US_ASCII));
    }

    @Test
    public void readTwelveIsAccepted() throws Exception {
        connect();
        BmcClient.Reply r = bmc.command(2 * 2048, 0xA8, 0, 0, 0, 0, 100, 0, 0, 0, 2, 0, 0);
        assertArrayEquals(Arrays.copyOfRange(image, 100 * 2048, 102 * 2048), r.data);
    }

    @Test
    public void readBeyondTheEndIsACheckConditionAndRequestSenseExplainsIt() throws Exception {
        connect();
        BmcClient.Reply r = bmc.command(2048, 0x28, 0, 0, 0, 4, 0, 0, 0, 1, 0); // LBA 1024 = fin
        assertEquals(2, r.status);
        assertEquals(0, r.data.length);
        BmcClient.Reply s = bmc.command(18, 0x03, 0, 0, 0, 18, 0);
        assertEquals(0, s.status);
        assertEquals(18, s.data.length);
        assertEquals(0x70, s.data[0]);
        assertEquals(5, s.data[2] & 0x0F);
        assertEquals(0x21, s.data[12]);
        BmcClient.Reply again = bmc.command(18, 0x03, 0, 0, 0, 18, 0);
        assertEquals(0, again.data[2]);
    }

    @Test
    public void readTocGivesOneDataTrackAndTheLeadOut() throws Exception {
        connect();
        BmcClient.Reply lba = bmc.command(20, 0x43, 0, 0, 0, 0, 0, 0, 0, 20, 0);
        assertArrayEquals(new byte[] {0, 0x12, 1, 1, 0, 0x14, 1, 0, 0, 0, 0, 0, 0, 0x14, (byte) 0xAA, 0, 0, 0, 4, 0},
                lba.data);
        BmcClient.Reply msf = bmc.command(20, 0x43, 2, 0, 0, 0, 0, 0, 0, 20, 0);
        // 1024 secteurs + 150 de pré-intervalle = 1174 images = 00:15:49
        assertArrayEquals(new byte[] {0, 0x12, 1, 1, 0, 0x14, 1, 0, 0, 0, 2, 0, 0, 0x14, (byte) 0xAA, 0, 0, 0, 15, 49},
                msf.data);
        BmcClient.Reply sessions = bmc.command(12, 0x43, 0, 1, 0, 0, 0, 0, 0, 12, 0);
        assertArrayEquals(new byte[] {0, 0x0A, 1, 1, 0, 0x14, 1, 0, 0, 0, 0, 0}, sessions.data);
    }

    @Test
    public void getConfigurationListsTheCdromProfileAndFeatures() throws Exception {
        connect();
        BmcClient.Reply r = bmc.command(256, 0x46, 0, 0, 0, 0, 0, 0, 1, 0, 0);
        assertEquals(0, r.status);
        assertEquals(r.data.length - 4, Lo100StorageProtocol.le32(swap(r.data), 0));
        assertEquals(0x00, r.data[6]);
        assertEquals(0x08, r.data[7]);
        // profils (0x0000), noyau (0x0001), ..., accès aléatoire (0x0010 : blocs de 2048), lecture CD (0x001E)
        assertEquals(8 + 8 + 8 + 8 + 8 + 12 + 8 + 4 + 4, r.data.length);
        assertEquals("profil courant CD-ROM dans la liste de profils", 0x08, r.data[13]);
        BmcClient.Reply one = bmc.command(256, 0x46, 2, 0, 0x10, 0, 0, 0, 1, 0, 0);
        assertEquals(8 + 12, one.data.length);
        assertEquals(0x10, one.data[9]);
        assertEquals("taille de bloc 0x0800", 0x08, one.data[14]);
    }

    @Test
    public void eventStatusSaysTheMediaIsPresent() throws Exception {
        connect();
        BmcClient.Reply r = bmc.command(8, 0x4A, 1, 0, 0, 0x10, 0, 0, 0, 8, 0);
        assertArrayEquals(new byte[] {0, 4, (byte) 0x84, 0, 0, 2, 0, 0}, r.data);
    }

    @Test
    public void modeSensePageTwoAReturnsTheAppletPage() throws Exception {
        connect();
        BmcClient.Reply r = bmc.command(34, 0x5A, 0, 0x2A, 0, 0, 0, 0, 0, 34, 0);
        assertEquals(34, r.data.length);
        assertEquals(0x2A, r.data[8]);
        assertEquals(0x18, r.data[9]);
        BmcClient.Reply bad = bmc.command(34, 0x5A, 0, 0x01, 0, 0, 0, 0, 0, 34, 0);
        assertEquals(2, bad.status);
    }

    @Test
    public void writeCommandsAreRefusedAndTheirDataIsDrained() throws Exception {
        connect();
        // WRITE(10) de 2 secteurs : 4096 octets sortants en deux paquets, le média reste en lecture seule
        bmc.sendCommand(0, 4096, 0x08, 0x2A, 0, 0, 0, 0, 0, 0, 0, 2, 0);
        bmc.sendDataOut(new byte[2048], false);
        bmc.sendDataOut(new byte[2048], true);
        BmcClient.Reply w = bmc.readReply();
        assertEquals(2, w.status);
        BmcClient.Reply s = bmc.command(18, 0x03, 0, 0, 0, 18, 0);
        assertEquals(5, s.data[2] & 0x0F);
        assertEquals(0x20, s.data[12]);
        BmcClient.Reply r = bmc.command(2048, 0x28, 0, 0, 0, 0, 0, 0, 0, 1, 0);
        assertArrayEquals(Arrays.copyOfRange(image, 0, 2048), r.data);
    }

    @Test
    public void busResetGetsNoReplyAndTheConnectionKeepsWorking() throws Exception {
        connect();
        bmc.sendBusReset();
        BmcClient.Reply r = bmc.command(0, 0, 0, 0, 0, 0, 0);
        assertEquals(0, r.status);
        assertEquals(0, r.firstSeq);
    }

    @Test
    public void aConnectionAskingForAnotherShareIsClosed() throws Exception {
        bmc.out.write(BmcClient.setup(0, Lo100StorageProtocol.SETUP_DISCOVERY, ""));
        bmc.out.flush();
        assertEquals(-1, bmc.in.read());
        assertTrue(events.isEmpty());
    }

    @Test
    public void aLastPartialSectorIsPaddedWithZeros() throws Exception {
        bmc.close();
        server.close();
        byte[] odd = TestIso.build(20 * 2048 + 100);
        start(odd);
        connect();
        BmcClient.Reply cap = bmc.command(8, 0x25, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        assertEquals(20, cap.data[3]);
        BmcClient.Reply r = bmc.command(2048, 0x28, 0, 0, 0, 0, 20, 0, 0, 1, 0);
        byte[] expected = new byte[2048];
        System.arraycopy(odd, 20 * 2048, expected, 0, 100);
        assertArrayEquals(expected, r.data);
    }

    @Test
    public void closingTheBmcConnectionIsReportedOnce() throws Exception {
        connect();
        bmc.command(0, 0, 0, 0, 0, 0, 0);
        bmc.close();
        waitFor("disconnected:null");
        assertEquals(1, events.stream().filter(e -> e.startsWith("disconnected")).count());
    }

    private static byte[] swap(byte[] b) {
        return new byte[] {b[3], b[2], b[1], b[0]};
    }

    private void waitFor(String event) throws InterruptedException {
        for (int i = 0; i < 100 && !events.contains(event); i++) {
            Thread.sleep(50);
        }
        assertTrue(event + " attendu parmi " + events, events.contains(event));
    }
}
