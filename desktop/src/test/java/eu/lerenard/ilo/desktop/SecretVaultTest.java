package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Base64;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;

public class SecretVaultTest {
    private Path file;

    @Before
    public void setUp() throws IOException {
        file = Files.createTempDirectory("ilo-vault").resolve(SecretVault.FILE_NAME);
    }

    private SecretVault open() throws IOException {
        return new SecretVault(file, 1000); // peu d'itérations : le test vérifie le format, pas le coût
    }

    @Test
    public void passwordsSurviveARestartOnlyWithTheRightPassphrase() throws Exception {
        SecretVault v = open();
        v.create("phrase secrète maître".toCharArray());
        v.put("srv-1", "Test-Pw-0123%");

        SecretVault again = open();
        assertTrue(again.exists());
        assertFalse(again.isUnlocked());
        assertTrue(again.has("srv-1"));
        assertFalse(again.unlock("mauvaise phrase".toCharArray()));
        assertThrows(IOException.class, () -> again.get("srv-1"));
        assertTrue(again.unlock("phrase secrète maître".toCharArray()));
        assertEquals("Test-Pw-0123%", again.get("srv-1"));
        assertNull(again.get("inconnu"));
    }

    @Test
    public void theFileNeverContainsThePasswordOrThePassphrase() throws Exception {
        SecretVault v = open();
        v.create("phrase secrète maître".toCharArray());
        v.put("srv-1", "Sup3r-S3cret-Pw");
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertFalse(text.contains("Sup3r-S3cret-Pw"));
        assertFalse(text.contains("phrase secrète"));
        if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
            Set<PosixFilePermission> p = Files.getPosixFilePermissions(file);
            assertEquals(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), p);
        }
    }

    @Test
    public void aCipherTextMovedToAnotherProfileIsRejected() throws Exception {
        SecretVault v = open();
        v.create("phrase secrète maître".toCharArray());
        v.put("srv-1", "mot-de-passe-1");
        v.put("srv-2", "mot-de-passe-2");
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        String id1 = Base64.getEncoder().encodeToString("srv-1".getBytes(StandardCharsets.UTF_8));
        String id2 = Base64.getEncoder().encodeToString("srv-2".getBytes(StandardCharsets.UTF_8));
        String line1 = null;
        String line2 = null;
        for (String l : text.split("\n")) {
            if (l.startsWith("entry " + id1 + " ")) {
                line1 = l;
            }
            if (l.startsWith("entry " + id2 + " ")) {
                line2 = l;
            }
        }
        String swapped = text.replace(line2, "entry " + id2 + " " + line1.substring(line1.indexOf(' ', 6) + 1));
        Files.write(file, swapped.getBytes(StandardCharsets.UTF_8));
        SecretVault tampered = open();
        assertTrue(tampered.unlock("phrase secrète maître".toCharArray()));
        assertEquals("mot-de-passe-1", tampered.get("srv-1"));
        assertThrows(IOException.class, () -> tampered.get("srv-2"));
    }

    @Test
    public void removalNeedsNoPassphraseAndShortPassphrasesAreRefused() throws Exception {
        SecretVault v = open();
        assertThrows(IOException.class, () -> v.create("court".toCharArray()));
        v.create("phrase secrète maître".toCharArray());
        v.put("srv-1", "x1");
        SecretVault locked = open();
        locked.remove("srv-1");
        assertFalse(open().has("srv-1"));
        assertThrows(IOException.class, () -> locked.put("srv-1", "x"));
    }
}
