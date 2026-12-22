package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.vmedia.ImageSource;
import eu.lerenard.ilo.core.vmedia.VirtualCd;
import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class ServerBackendTest {
    private static final String CORE = FakeSession.ok(
            "<GET_FW_VERSION FIRMWARE_VERSION=\"1.94\" FIRMWARE_DATE=\"Dec 06 2020\" MANAGEMENT_PROCESSOR=\"iLO3\" "
                    + "LICENSE_TYPE=\"iLO 3 Advanced\"/>"
                    + "<SERVER_NAME VALUE=\"ml110-G7\"/><GET_HOST_POWER HOST_POWER=\"ON\"/>"
                    + "<GET_UID_STATUS UID=\"OFF\"/><SERVER_POWER_ON_MINUTES VALUE=\"13737\"/>"
                    + "<GET_PRODUCT_NAME><PRODUCT_NAME VALUE=\"ProLiant ML110 G7\"/></GET_PRODUCT_NAME>");
    private static final String HEALTH = FakeSession.ok(
            "<GET_EMBEDDED_HEALTH_DATA><FANS><FAN><ZONE VALUE=\"System\"/><LABEL VALUE=\"Fan 1\"/>"
                    + "<STATUS VALUE=\"OK\"/><SPEED VALUE=\"31\" UNIT=\"Percentage\"/></FAN></FANS>"
                    + "<POWER_SUPPLIES><POWER_SUPPLY_SUMMARY><PRESENT_POWER_READING VALUE=\"121 Watts\"/>"
                    + "</POWER_SUPPLY_SUMMARY></POWER_SUPPLIES></GET_EMBEDDED_HEALTH_DATA>");

    private static IloServer server(Generation g) {
        IloServer s = new IloServer();
        s.id = "t";
        s.name = "test";
        s.host = "192.0.2.1";
        s.user = "u";
        s.password = "p";
        s.generation = g;
        s.pinnedCertSha256 = "00";
        return s;
    }

    /** Gestionnaire configurable : une panne de santé ou de lecture de watts peut être simulée. */
    private static final class Script implements FakeSession.Handler {
        volatile boolean healthFails;
        volatile boolean healthUnsupported;
        final List<String> blocks = new ArrayList<>();

        @Override
        public String respond(String block) throws IOException {
            blocks.add(block);
            if (block.contains("GET_FW_VERSION")) {
                return CORE;
            }
            if (block.contains("GET_EMBEDDED_HEALTH")) {
                if (healthFails) {
                    throw new IOException("boom");
                }
                return healthUnsupported ? FakeSession.UNSUPPORTED : HEALTH;
            }
            return FakeSession.UNSUPPORTED;
        }
    }

    private static ServerBackend backend(IloServer s, Script script, List<FakeSession> sessions) {
        SessionFactory f = srv -> {
            FakeSession fs = new FakeSession(srv, script);
            sessions.add(fs);
            return fs;
        };
        return new ServerBackend(s, f, new RibclSnapshotSource(s.generation, f, host -> "ProLiant ML350 G6"));
    }

    private static final class Capture implements ServerBackend.Listener {
        final List<Snapshot> snapshots = new ArrayList<>();
        final List<Throwable> errors = new ArrayList<>();

        @Override
        public void snapshot(Snapshot s) {
            snapshots.add(s);
        }

        @Override
        public void failed(Throwable error, Snapshot last) {
            errors.add(error);
        }
    }

    @Test
    public void cycleBuildsASnapshotFromReadOnlyRibclAndClosesTheSession() throws Exception {
        Script script = new Script();
        List<FakeSession> sessions = new ArrayList<>();
        ServerBackend b = backend(server(Generation.ILO3), script, sessions);
        Capture c = new Capture();
        b.setListener(c);
        b.cycle();
        assertEquals(1, c.snapshots.size());
        Snapshot s = c.snapshots.get(0);
        assertTrue(s.isOn());
        assertEquals("ml110-G7", s.serverName);
        assertEquals("ProLiant ML110 G7", s.model);
        assertEquals("1.94", s.firmware.version());
        assertEquals(Long.valueOf(13737), s.powerOnMinutes);
        assertEquals(1, s.health.fans().size());
        assertEquals(Integer.valueOf(121), s.watts);
        assertEquals(1, b.powerHistory().size());
        assertTrue(sessions.get(0).closed);
        for (String block : script.blocks) {
            assertFalse("lecture seule : " + block, block.toLowerCase().contains("mode=\"write\""));
        }
    }

    @Test
    public void ilo2ModelComesFromDetection() throws Exception {
        Script script = new Script();
        IloServer srv = server(Generation.ILO2);
        ServerBackend b = backend(srv, script, new ArrayList<>());
        Capture c = new Capture();
        b.setListener(c);
        b.cycle();
        assertEquals("ProLiant ML350 G6", c.snapshots.get(0).model);
        for (String block : script.blocks) {
            assertFalse(block.contains("GET_PRODUCT_NAME")); // n'existe pas sur l'iLO 2
        }
    }

    @Test
    public void unsupportedHealthIsNotAnError() {
        Script script = new Script();
        script.healthUnsupported = true;
        ServerBackend b = backend(server(Generation.ILO3), script, new ArrayList<>());
        Capture c = new Capture();
        b.setListener(c);
        b.cycle();
        Snapshot s = c.snapshots.get(0);
        assertNull(s.health);
        assertTrue(s.warnings.isEmpty());
        assertNull(s.watts); // allumé, aucune source de mesure
    }

    @Test
    public void partialFailureKeepsThePreviousHealthAndReportsAWarning() {
        Script script = new Script();
        ServerBackend b = backend(server(Generation.ILO3), script, new ArrayList<>());
        Capture c = new Capture();
        b.setListener(c);
        b.cycle();
        script.healthFails = true;
        b.cycle();
        assertEquals(2, c.snapshots.size());
        Snapshot first = c.snapshots.get(0);
        Snapshot second = c.snapshots.get(1);
        assertSame(first.health, second.health);
        assertEquals(1, second.warnings.size());
        assertTrue(second.warnings.get(0).contains("boom"));
        assertEquals(Integer.valueOf(121), second.watts);
    }

    @Test
    public void totalFailureKeepsTheLastSnapshotAndReportsTheError() {
        Script script = new Script();
        boolean[] fail = {false};
        SessionFactory f = srv -> {
            if (fail[0]) {
                throw new IOException("réseau coupé");
            }
            return new FakeSession(srv, script);
        };
        IloServer srv = server(Generation.ILO3);
        ServerBackend b = new ServerBackend(srv, f, new RibclSnapshotSource(Generation.ILO3, f, h -> null));
        Capture c = new Capture();
        b.setListener(c);
        b.cycle();
        Snapshot good = b.last();
        assertNotNull(good);
        fail[0] = true;
        b.cycle();
        assertEquals(1, c.errors.size());
        assertEquals("réseau coupé", c.errors.get(0).getMessage());
        assertSame(good, b.last());
        assertEquals(1, c.snapshots.size());
    }

    @Test
    public void pausedBackendDoesNotTouchTheNetwork() {
        Script script = new Script();
        List<FakeSession> sessions = new ArrayList<>();
        ServerBackend b = backend(server(Generation.ILO3), script, sessions);
        b.setPaused(true);
        b.cycle();
        assertTrue(sessions.isEmpty());
        b.setPaused(false);
        b.cycle();
        assertEquals(1, sessions.size());
    }

    @Test
    public void closedBackendStopsPollingAndNotifications() throws Exception {
        Script script = new Script();
        List<FakeSession> sessions = new ArrayList<>();
        ServerBackend b = backend(server(Generation.ILO3), script, sessions);
        Capture c = new Capture();
        b.start(c);
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (c.snapshots.isEmpty() && System.nanoTime() < end) {
            Thread.sleep(10);
        }
        assertFalse("la première lecture est immédiate", c.snapshots.isEmpty());
        b.close();
        int sessionsAtClose = sessions.size();
        b.refreshNow();
        b.cycle();
        Thread.sleep(100);
        assertEquals(sessionsAtClose, sessions.size());
    }

    @Test
    public void submitRunsOnTheWorkerThreadAndClosesTheSession() throws Exception {
        Script script = new Script();
        List<FakeSession> sessions = new ArrayList<>();
        ServerBackend b = backend(server(Generation.ILO3), script, sessions);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> thread = new AtomicReference<>();
        b.submit(s -> Thread.currentThread().getName(), name -> {
            thread.set(name);
            done.countDown();
        }, t -> done.countDown());
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertTrue(thread.get().startsWith("ilo-"));
        assertNotNull(thread.get());
        assertTrue(sessions.get(0).closed);
        b.close();
    }

    @Test
    public void localIsoStaysReadableUntilEjectWithoutRibcl() throws Exception {
        byte[] content = {5, 6, 7};
        Path iso = Files.createTempFile("ilo-desktop-", ".iso");
        try {
            Files.write(iso, content);
            for (Generation generation : Generation.values()) {
                FakeSession session = isoSession(generation);
                AtomicReference<TestCd> mounted = new AtomicReference<>();
                session.mount = (image, listener) -> {
                    TestCd cd = new TestCd(image);
                    mounted.set(cd);
                    return cd;
                };
                try (ServerBackend backend = mediaBackend(session)) {
                    mount(backend, iso).get(5, TimeUnit.SECONDS);
                    byte[] data = new byte[content.length];
                    assertEquals(3, mounted.get().image.read(0, data, 0, data.length));
                    assertArrayEquals(content, data);
                    CompletableFuture<Void> ejected = new CompletableFuture<>();
                    backend.ejectIso(() -> ejected.complete(null), ejected::completeExceptionally);
                    ejected.get(5, TimeUnit.SECONDS);
                    assertThrows(ClosedChannelException.class, () -> mounted.get().image.read(0, data, 0, 1));
                    assertArrayEquals(content, Files.readAllBytes(iso));
                }
            }
        } finally {
            Files.delete(iso);
        }
    }

    @Test
    public void closingDashboardDuringMountStillEjectsImage() throws Exception {
        Path iso = Files.createTempFile("ilo-desktop-", ".iso");
        CountDownLatch handshake = new CountDownLatch(1);
        CountDownLatch finishHandshake = new CountDownLatch(1);
        FakeSession session = isoSession(Generation.LO100);
        AtomicReference<TestCd> mounted = new AtomicReference<>();
        session.mount = (image, listener) -> {
            handshake.countDown();
            try {
                if (!finishHandshake.await(5, TimeUnit.SECONDS)) {
                    throw new IOException("Handshake stalled");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            TestCd cd = new TestCd(image);
            mounted.set(cd);
            return cd;
        };
        try (ServerBackend backend = mediaBackend(session)) {
            mount(backend, iso);
            assertTrue(handshake.await(5, TimeUnit.SECONDS));
            CompletableFuture<Void> stopped = backend.closeAsync();
            finishHandshake.countDown();
            stopped.get(5, TimeUnit.SECONDS);
            assertFalse(mounted.get().isOpen());
        } finally {
            finishHandshake.countDown();
            Files.delete(iso);
        }
    }

    @Test
    public void failedMountAlsoReleasesTheLocalImage() throws Exception {
        Path iso = Files.createTempFile("ilo-desktop-", ".iso");
        try {
            Files.write(iso, new byte[] {1});
            FakeSession session = isoSession(Generation.ILO2);
            AtomicReference<ImageSource> opened = new AtomicReference<>();
            session.mount = (image, listener) -> {
                opened.set(image);
                throw new IOException("Média refusé");
            };
            try (ServerBackend backend = mediaBackend(session)) {
                var failure = assertThrows(java.util.concurrent.ExecutionException.class,
                        () -> mount(backend, iso).get(5, TimeUnit.SECONDS));
                assertEquals("Média refusé", failure.getCause().getMessage());
                assertThrows(ClosedChannelException.class, () -> opened.get().read(0, new byte[1], 0, 1));
            }
        } finally {
            Files.delete(iso);
        }
    }

    @Test
    public void sessionFactoryDoesNotAllowCleartextForAnExistingTlsPin() throws Exception {
        IloServer lo = server(Generation.LO100);
        assertThrows(IOException.class, () -> SessionFactory.DEFAULT.open(lo));
        lo.pinnedCertSha256 = null;
        try (IloSession session = SessionFactory.DEFAULT.open(lo)) {
            assertThrows(IOException.class, () -> session.ribcl("<RIB_INFO MODE=\"read\"/>"));
        }
        IloServer ilo = server(Generation.ILO3);
        ilo.pinnedCertSha256 = null;
        assertThrows(IOException.class, () -> SessionFactory.DEFAULT.open(ilo));
    }

    private static FakeSession isoSession(Generation generation) {
        IloServer remote = server(generation);
        if (generation == Generation.LO100) {
            remote.pinnedCertSha256 = null;
        }
        return new FakeSession(remote, block -> {
            throw new AssertionError("Unexpected RIBCL request for local ISO: " + block);
        });
    }

    private static ServerBackend mediaBackend(FakeSession session) {
        return new ServerBackend(session.server(), srv -> session, null);
    }

    private static CompletableFuture<VirtualCd> mount(ServerBackend backend, Path iso) {
        CompletableFuture<VirtualCd> result = new CompletableFuture<>();
        backend.mountIso(iso, null, result::complete, result::completeExceptionally);
        return result;
    }

    private static final class TestCd implements VirtualCd {
        final ImageSource image;
        boolean open = true;

        TestCd(ImageSource image) {
            this.image = image;
        }

        @Override public boolean isOpen() { return open; }

        @Override public long bytesRead() { return 0; }

        @Override public void close() {
            try {
                image.close();
                open = false;
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }
    }

    @Test
    public void refreshPeriodDependsOnGeneration() {
        assertEquals(15, new RibclSnapshotSource(Generation.ILO3, null).refreshSeconds());
        assertEquals(30, new RibclSnapshotSource(Generation.ILO2, null).refreshSeconds());
    }
}
