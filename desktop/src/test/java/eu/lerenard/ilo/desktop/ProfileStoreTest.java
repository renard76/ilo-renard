package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class ProfileStoreTest {
    private Path dir;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("ilo-store").resolve("cfg");
    }

    @After
    public void tearDown() throws IOException {
        if (Files.exists(dir)) {
            try (java.util.stream.Stream<Path> s = Files.walk(dir.getParent())) {
                s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static ServerProfile profile(String name, String host) {
        ServerProfile p = new ServerProfile();
        p.name = name;
        p.host = host;
        p.user = "admin \"quoted\"";
        p.generation = Generation.ILO3;
        p.pinnedCertSha256 = "ab12cd";
        p.keyboard = "QWERTY";
        p.invertMouseY = true;
        return p;
    }

    @Test
    public void roundTripKeepsEveryField() throws IOException {
        ProfileStore s = new ProfileStore(dir);
        ServerProfile p = profile("Atelier\né", "192.168.1.238");
        s.put(p);
        ServerProfile r = new ProfileStore(dir).find(p.id);
        assertNotNull(r);
        assertEquals(p.name, r.name);
        assertEquals(p.host, r.host);
        assertEquals(p.user, r.user);
        assertEquals(Generation.ILO3, r.generation);
        assertEquals("ab12cd", r.pinnedCertSha256);
        assertEquals("QWERTY", r.keyboard);
        assertTrue(r.invertMouseY);
    }

    @Test
    public void passwordIsNeverWritten() throws IOException {
        IloServer server = new IloServer();
        server.id = "srv-1";
        server.name = "n";
        server.host = "h";
        server.user = "u";
        server.password = "Sup3r-S3cret-Pw";
        server.generation = Generation.ILO2;
        ProfileStore s = new ProfileStore(dir);
        s.put(ServerProfile.from(server));
        SessionSecrets.put("srv-1", server.password);
        s.put(s.find("srv-1")); // une seconde écriture, mot de passe présent en mémoire
        String text = new String(Files.readAllBytes(s.file()), StandardCharsets.UTF_8);
        assertFalse(text.contains("Sup3r-S3cret-Pw"));
        assertFalse(text.toLowerCase().contains("password"));
        for (Path p : (Iterable<Path>) Files.list(dir)::iterator) {
            assertFalse(new String(Files.readAllBytes(p), StandardCharsets.UTF_8).contains("Sup3r-S3cret-Pw"));
        }
        SessionSecrets.forget("srv-1");
    }

    @Test
    public void filePermissionsAreOwnerOnlyOnPosix() throws IOException {
        if (!dir.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            return;
        }
        ProfileStore s = new ProfileStore(dir);
        s.put(profile("a", "h"));
        Set<PosixFilePermission> f = Files.getPosixFilePermissions(s.file());
        Set<PosixFilePermission> d = Files.getPosixFilePermissions(dir);
        assertEquals(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"), f);
        assertEquals(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"), d);
        try (java.util.stream.Stream<Path> l = Files.list(dir)) {
            assertEquals("pas de fichier temporaire résiduel", 1, l.count());
        }
    }

    @Test
    public void updateReplacesAndRemoveDeletes() throws IOException {
        ProfileStore s = new ProfileStore(dir);
        ServerProfile p = profile("a", "h1");
        s.put(p);
        p.host = "h2";
        s.put(p);
        assertEquals(1, s.list().size());
        assertEquals("h2", new ProfileStore(dir).find(p.id).host);
        s.remove(p.id);
        assertNull(new ProfileStore(dir).find(p.id));
    }

    @Test
    public void unreadableFileIsSetAsideNotOverwritten() throws IOException {
        Files.createDirectories(dir);
        Files.write(dir.resolve(ProfileStore.FILE_NAME), "{ ceci n'est pas du json".getBytes(StandardCharsets.UTF_8));
        ProfileStore s = new ProfileStore(dir);
        assertTrue(s.list().isEmpty());
        assertNotNull(s.recoveredFrom());
        assertTrue(Files.exists(java.nio.file.Paths.get(s.recoveredFrom())));
    }

    @Test
    public void unknownGenerationIsKeptAsNull() {
        String json = "{\"version\":1,\"servers\":[{\"id\":\"x\",\"name\":\"n\",\"host\":\"h\",\"user\":\"u\","
                + "\"generation\":\"ILO9\",\"pinnedCertSha256\":\"\",\"keyboard\":\"bogus\"}]}";
        ServerProfile p = ProfileStore.parse(json).get(0);
        assertNull(p.generation);
        assertNull(p.pinnedCertSha256);
        assertEquals("AZERTY", p.keyboard);
    }

    @Test
    public void lo100ProfileRoundTrips() throws IOException {
        ProfileStore s = new ProfileStore(dir);
        ServerProfile p = new ServerProfile();
        p.name = "ML150";
        p.host = "192.168.1.249";
        p.user = "admin";
        p.generation = Generation.LO100;
        s.put(p);
        ServerProfile r = new ProfileStore(dir).find(p.id);
        assertEquals(Generation.LO100, r.generation);
        assertNull(r.pinnedCertSha256);
    }
}
