package eu.lerenard.ilo.desktop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Coffre facultatif des mots de passe enregistrés (fichier {@code secrets.vault} du dossier de configuration).
 * Chaque mot de passe est chiffré en AES-256-GCM avec une clé dérivée par PBKDF2-HMAC-SHA256 d'une phrase secrète
 * maître que l'utilisateur saisit une fois par session ; la phrase secrète n'est jamais écrite. L'identifiant du
 * profil est lié à chaque chiffré (données authentifiées), ce qui interdit de déplacer un chiffré vers un autre profil.
 */
public final class SecretVault {
    public static final String FILE_NAME = "secrets.vault";
    static final int ITERATIONS = 210_000;
    private static final String HEADER = "ilo-renard-vault 1";
    private static final String CHECK_ID = "\u0000check";
    private static final String CHECK_TEXT = "ilo-renard";
    private static final int KEY_BITS = 256;
    private static final int TAG_BITS = 128;
    private static final int IV_BYTES = 12;
    private static final int SALT_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Path file;
    private final int iterations;
    private final Map<String, String> entries = new LinkedHashMap<>();
    private byte[] salt;
    private String check;
    private SecretKeySpec key;

    public SecretVault(Path file) throws IOException {
        this(file, ITERATIONS);
    }

    /** Nombre d'itérations réglable pour les tests. */
    SecretVault(Path file, int iterations) throws IOException {
        this.file = file;
        this.iterations = iterations;
        load();
    }

    /** Vrai si une phrase secrète a déjà été définie (le fichier existe). */
    public synchronized boolean exists() {
        return salt != null;
    }

    public synchronized boolean isUnlocked() {
        return key != null;
    }

    /** Vrai si un mot de passe est enregistré pour ce profil (sans déverrouiller). */
    public synchronized boolean has(String profileId) {
        return profileId != null && entries.containsKey(profileId);
    }

    /** Définit la phrase secrète d'un coffre qui n'existe pas encore, puis le déverrouille. */
    public synchronized void create(char[] passphrase) throws IOException {
        if (exists()) {
            throw new IOException(I18n.f("Le coffre existe déjà."));
        }
        requirePassphrase(passphrase);
        salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        key = derive(passphrase, salt, iterations);
        check = encrypt(CHECK_ID, CHECK_TEXT);
        write();
    }

    /** Déverrouille avec la phrase secrète ; faux si elle est incorrecte. */
    public synchronized boolean unlock(char[] passphrase) {
        if (!exists() || passphrase == null || passphrase.length == 0) {
            return false;
        }
        SecretKeySpec candidate = derive(passphrase, salt, iterations);
        try {
            if (!CHECK_TEXT.equals(decrypt(candidate, CHECK_ID, check))) {
                return false;
            }
        } catch (GeneralSecurityException | IllegalArgumentException wrong) {
            return false;
        }
        key = candidate;
        return true;
    }

    /** Oublie la clé en mémoire ; les mots de passe restent chiffrés sur disque. */
    public synchronized void lock() {
        key = null;
    }

    /** Mot de passe enregistré, ou {@code null} s'il n'y en a pas ; le coffre doit être déverrouillé. */
    public synchronized String get(String profileId) throws IOException {
        String stored = profileId == null ? null : entries.get(profileId);
        if (stored == null) {
            return null;
        }
        requireUnlocked();
        try {
            return decrypt(key, profileId, stored);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IOException(I18n.f("Mot de passe enregistré illisible pour ce serveur."), e);
        }
    }

    /** Enregistre (ou remplace) un mot de passe ; le coffre doit être déverrouillé. */
    public synchronized void put(String profileId, String password) throws IOException {
        requireUnlocked();
        if (profileId == null || profileId.isEmpty() || password == null || password.isEmpty()) {
            throw new IOException("Profil ou mot de passe manquant.");
        }
        entries.put(profileId, encrypt(profileId, password));
        write();
    }

    /** Supprime l'entrée d'un profil ; ne demande pas la phrase secrète. */
    public synchronized void remove(String profileId) throws IOException {
        if (profileId != null && entries.remove(profileId) != null) {
            write();
        }
    }

    // ---- chiffrement ---------------------------------------------------------------------------------

    private static SecretKeySpec derive(char[] passphrase, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(passphrase, salt, iterations, KEY_BITS);
        try {
            byte[] raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            try {
                return new SecretKeySpec(raw, "AES");
            } finally {
                Arrays.fill(raw, (byte) 0);
            }
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2 indisponible", e);
        } finally {
            spec.clearPassword();
        }
    }

    private String encrypt(String id, String plain) throws IOException {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            c.updateAAD(id.getBytes(StandardCharsets.UTF_8));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            Base64.Encoder b64 = Base64.getEncoder();
            return b64.encodeToString(iv) + ":" + b64.encodeToString(ct);
        } catch (GeneralSecurityException e) {
            throw new IOException("Chiffrement impossible", e);
        }
    }

    private static String decrypt(SecretKeySpec k, String id, String stored) throws GeneralSecurityException {
        int sep = stored.indexOf(':');
        if (sep < 0) {
            throw new IllegalArgumentException("entrée mal formée");
        }
        byte[] iv = Base64.getDecoder().decode(stored.substring(0, sep));
        byte[] ct = Base64.getDecoder().decode(stored.substring(sep + 1));
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(TAG_BITS, iv));
        c.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        return new String(c.doFinal(ct), StandardCharsets.UTF_8);
    }

    private void requireUnlocked() throws IOException {
        if (key == null) {
            throw new IOException(I18n.f("Le coffre est verrouillé."));
        }
    }

    private static void requirePassphrase(char[] passphrase) throws IOException {
        if (passphrase == null || passphrase.length < 8) {
            throw new IOException(I18n.f("La phrase secrète doit faire au moins 8 caractères."));
        }
    }

    // ---- fichier -------------------------------------------------------------------------------------

    private void load() throws IOException {
        if (!Files.exists(file)) {
            return;
        }
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        String[] lines = text.split("\\R");
        if (lines.length < 3 || !HEADER.equals(lines[0]) || !lines[1].startsWith("salt ")
                || !lines[2].startsWith("check ")) {
            throw new IOException("Fichier de coffre illisible : " + file);
        }
        salt = Base64.getDecoder().decode(lines[1].substring(5));
        check = lines[2].substring(6);
        for (int i = 3; i < lines.length; i++) {
            String line = lines[i];
            if (line.startsWith("entry ")) {
                int sep = line.indexOf(' ', 6);
                if (sep > 6) {
                    String id = new String(Base64.getDecoder().decode(line.substring(6, sep)), StandardCharsets.UTF_8);
                    entries.put(id, line.substring(sep + 1));
                }
            }
        }
    }

    private void write() throws IOException {
        StringBuilder b = new StringBuilder(HEADER).append('\n');
        b.append("salt ").append(Base64.getEncoder().encodeToString(salt)).append('\n');
        b.append("check ").append(check).append('\n');
        for (Map.Entry<String, String> e : entries.entrySet()) {
            b.append("entry ").append(Base64.getEncoder().encodeToString(e.getKey().getBytes(StandardCharsets.UTF_8)))
                    .append(' ').append(e.getValue()).append('\n');
        }
        Path dir = file.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, FILE_NAME, ".tmp");
        try {
            restrict(tmp);
            Files.write(tmp, b.toString().getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void restrict(Path p) {
        try {
            Files.setPosixFilePermissions(p, EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        } catch (UnsupportedOperationException | IOException windows) {
            // Windows : le dossier %APPDATA% de l'utilisateur est déjà privé.
        }
    }
}
