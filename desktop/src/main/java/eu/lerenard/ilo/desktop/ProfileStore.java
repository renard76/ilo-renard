package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.catalog.MiniJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Profils des serveurs dans {@code servers.json} (dossier de configuration de l'utilisateur, accessible à lui seul).
 * Le fichier contient nom, adresse, utilisateur, génération, empreinte épinglée et préférences de console ; jamais de
 * mot de passe (le profil n'en possède pas ; les mots de passe enregistrés sont dans {@link SecretVault}).
 */
public final class ProfileStore {
    public static final String FILE_NAME = "servers.json";
    private static final int VERSION = 1;

    private static volatile ProfileStore shared;

    private final Path dir;
    private final Path file;
    private final List<ServerProfile> profiles = new ArrayList<>();
    private String recoveredFrom;

    /** Ouvre le dépôt dans {@code dir} (créé si besoin) et charge le fichier existant. */
    public ProfileStore(Path dir) throws IOException {
        this.dir = dir;
        this.file = dir.resolve(FILE_NAME);
        load();
    }

    /** Dépôt partagé du processus, dans le dossier de configuration par défaut. */
    public static synchronized ProfileStore shared() throws IOException {
        if (shared == null) {
            shared = new ProfileStore(ConfigDirs.defaultDir());
        }
        return shared;
    }

    public Path file() {
        return file;
    }

    /** Si un fichier illisible a été mis de côté au chargement : son nouveau chemin, sinon {@code null}. */
    public synchronized String recoveredFrom() {
        return recoveredFrom;
    }

    public synchronized List<ServerProfile> list() {
        List<ServerProfile> out = new ArrayList<>();
        for (ServerProfile p : profiles) {
            out.add(p.copy());
        }
        return Collections.unmodifiableList(out);
    }

    public synchronized ServerProfile find(String id) {
        for (ServerProfile p : profiles) {
            if (p.id.equals(id)) {
                return p.copy();
            }
        }
        return null;
    }

    /** Ajoute ou remplace (même {@code id}) puis enregistre. */
    public synchronized void put(ServerProfile p) throws IOException {
        ServerProfile c = p.copy();
        for (int i = 0; i < profiles.size(); i++) {
            if (profiles.get(i).id.equals(c.id)) {
                profiles.set(i, c);
                save();
                return;
            }
        }
        profiles.add(c);
        save();
    }

    public synchronized void remove(String id) throws IOException {
        if (profiles.removeIf(p -> p.id.equals(id))) {
            save();
        }
        SessionSecrets.forget(id);
        SessionSecrets.forgetStored(id);
    }

    // ---- lecture ---------------------------------------------------------------------------------------

    private void load() throws IOException {
        if (!Files.exists(file)) {
            return;
        }
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        try {
            profiles.addAll(parse(text));
        } catch (IllegalArgumentException | ClassCastException e) {
            Path aside = dir.resolve(FILE_NAME + ".illisible-" + System.currentTimeMillis());
            Files.move(file, aside, StandardCopyOption.REPLACE_EXISTING);
            recoveredFrom = aside.toString();
        }
    }

    /** Analyse un document {@code servers.json} (visible pour les tests). */
    @SuppressWarnings("unchecked")
    static List<ServerProfile> parse(String json) {
        Object root = MiniJson.parse(json);
        if (!(root instanceof Map)) {
            throw new IllegalArgumentException("racine inattendue");
        }
        Object list = ((Map<String, Object>) root).get("servers");
        List<ServerProfile> out = new ArrayList<>();
        if (list == null) {
            return out;
        }
        for (Object o : (List<Object>) list) {
            Map<String, Object> m = (Map<String, Object>) o;
            ServerProfile p = new ServerProfile();
            p.id = str(m, "id", p.id);
            p.name = str(m, "name", "");
            p.host = str(m, "host", "");
            p.user = str(m, "user", "");
            String g = str(m, "generation", "");
            try {
                p.generation = g.isEmpty() ? null : Generation.valueOf(g.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                p.generation = null;
            }
            String pin = str(m, "pinnedCertSha256", "");
            p.pinnedCertSha256 = pin.isEmpty() ? null : pin.toLowerCase(Locale.ROOT);
            p.keyboard = HostKeyboard.parse(str(m, "keyboard", "")).name();
            p.invertMouseY = Boolean.TRUE.equals(m.get("invertMouseY"));
            p.zoom = str(m, "zoom", "FIT");
            p.mouseCalibration = str(m, "mouseCalibration", "");
            p.mouseRelative = Boolean.TRUE.equals(m.get("mouseRelative"));
            out.add(p);
        }
        return out;
    }

    private static String str(Map<String, Object> m, String key, String dflt) {
        Object v = m.get(key);
        return v instanceof String ? (String) v : dflt;
    }

    // ---- écriture --------------------------------------------------------------------------------------

    /** Sérialise les profils (visible pour les tests). */
    static String toJson(List<ServerProfile> list) {
        StringBuilder b = new StringBuilder();
        b.append("{\n  \"version\": ").append(VERSION).append(",\n  \"servers\": [");
        for (int i = 0; i < list.size(); i++) {
            ServerProfile p = list.get(i);
            b.append(i == 0 ? "\n" : ",\n");
            b.append("    {\n");
            field(b, "id", p.id, true);
            field(b, "name", p.name, true);
            field(b, "host", p.host, true);
            field(b, "user", p.user, true);
            field(b, "generation", p.generation == null ? "" : p.generation.name(), true);
            field(b, "pinnedCertSha256", p.pinnedCertSha256 == null ? "" : p.pinnedCertSha256, true);
            field(b, "keyboard", p.keyboard, true);
            field(b, "zoom", p.zoom, true);
            field(b, "mouseCalibration", p.mouseCalibration == null ? "" : p.mouseCalibration, true);
            b.append("      \"mouseRelative\": ").append(p.mouseRelative).append(",\n");
            b.append("      \"invertMouseY\": ").append(p.invertMouseY).append('\n');
            b.append("    }");
        }
        b.append(list.isEmpty() ? "]\n}\n" : "\n  ]\n}\n");
        return b.toString();
    }

    private static void field(StringBuilder b, String key, String value, boolean comma) {
        b.append("      ").append(quote(key)).append(": ").append(quote(value)).append(comma ? ",\n" : "\n");
    }

    static String quote(String s) {
        StringBuilder b = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    b.append("\\\"");
                    break;
                case '\\':
                    b.append("\\\\");
                    break;
                case '\n':
                    b.append("\\n");
                    break;
                case '\r':
                    b.append("\\r");
                    break;
                case '\t':
                    b.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        b.append(String.format("\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
            }
        }
        return b.append('"').toString();
    }

    private void save() throws IOException {
        ensureDir();
        Path tmp = createPrivateTemp();
        try {
            Files.write(tmp, toJson(profiles).getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
        restrict(file, false);
    }

    private void ensureDir() throws IOException {
        if (Files.isDirectory(dir)) {
            restrict(dir, true);
            return;
        }
        if (posix()) {
            Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } else {
            Files.createDirectories(dir);
        }
        restrict(dir, true);
    }

    private Path createPrivateTemp() throws IOException {
        if (posix()) {
            FileAttribute<Set<PosixFilePermission>> attr =
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
            return Files.createTempFile(dir, "servers", ".tmp", attr);
        }
        return Files.createTempFile(dir, "servers", ".tmp");
    }

    private boolean posix() {
        return dir.getFileSystem().supportedFileAttributeViews().contains("posix");
    }

    /** Accès réservé au propriétaire : mode 0700/0600 (POSIX) ou ACL à l'unique propriétaire (Windows). */
    private void restrict(Path p, boolean directory) throws IOException {
        if (posix()) {
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString(directory ? "rwx------" : "rw-------"));
            return;
        }
        AclFileAttributeView acl = Files.getFileAttributeView(p, AclFileAttributeView.class);
        if (acl == null) {
            return;
        }
        UserPrincipal owner = Files.getOwner(p);
        AclEntry.Builder e = AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(owner)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class));
        if (directory) {
            e.setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT);
        }
        acl.setAcl(Collections.singletonList(e.build()));
    }
}
