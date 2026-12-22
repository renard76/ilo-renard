package eu.lerenard.ilo.desktop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.EnumSet;

/**
 * Clé aléatoire locale (fichier {@code vault.key}, lisible par l'utilisateur seul) servant de phrase secrète au
 * {@link SecretVault} quand l'utilisateur ne veut pas en saisir une. Protège les mots de passe enregistrés contre une
 * simple lecture du fichier de profils ou d'une sauvegarde, pas contre quelqu'un qui lit tout le dossier de l'utilisateur.
 */
final class LocalVaultKey {
    static final String FILE_NAME = "vault.key";

    private LocalVaultKey() {
    }

    static Path file() {
        return ConfigDirs.defaultDir().resolve(FILE_NAME);
    }

    static boolean exists() {
        return Files.isRegularFile(file());
    }

    /** Lit la clé, ou {@code null} si absente ou illisible. */
    static char[] read() {
        try {
            return Files.readString(file(), StandardCharsets.UTF_8).trim().toCharArray();
        } catch (IOException absent) {
            return null;
        }
    }

    /** Crée une nouvelle clé (écrase l'ancienne) et la renvoie. */
    static char[] create() throws IOException {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        String text = Base64.getEncoder().encodeToString(raw);
        java.util.Arrays.fill(raw, (byte) 0);
        Path f = file();
        Files.createDirectories(f.toAbsolutePath().getParent());
        Files.deleteIfExists(f);
        Files.createFile(f);
        try {
            Files.setPosixFilePermissions(f, EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        } catch (UnsupportedOperationException | IOException windows) {
            // Windows : %APPDATA% est déjà privé à l'utilisateur.
        }
        Files.write(f, text.getBytes(StandardCharsets.UTF_8));
        return text.toCharArray();
    }

    static void delete() throws IOException {
        Files.deleteIfExists(file());
    }
}
