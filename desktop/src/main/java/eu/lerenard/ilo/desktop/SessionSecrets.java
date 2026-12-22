package eu.lerenard.ilo.desktop;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/**
 * Mots de passe gardés en mémoire pour la durée du processus, par identifiant de profil. Un mot de passe n'est écrit
 * que si l'utilisateur l'a demandé : il est alors chiffré dans le {@link SecretVault}, déverrouillé une fois par
 * session par la phrase secrète maître.
 */
public final class SessionSecrets {
    private static final Map<String, String> PASSWORDS = new ConcurrentHashMap<>();
    private static volatile SecretVault vault;
    private static volatile BooleanSupplier unlocker;

    private SessionSecrets() {
    }

    /** Mot de passe de la session ou, à défaut, celui du coffre (phrase secrète demandée au besoin). */
    public static String get(String profileId) {
        if (profileId == null) {
            return null;
        }
        String memory = PASSWORDS.get(profileId);
        if (memory != null) {
            return memory;
        }
        try {
            SecretVault v = vault();
            if (!v.has(profileId)) {
                return null;
            }
            BooleanSupplier ask = unlocker;
            if (!v.isUnlocked() && (ask == null || !ask.getAsBoolean())) {
                return null;
            }
            String stored = v.get(profileId);
            if (stored != null) {
                PASSWORDS.put(profileId, stored);
            }
            return stored;
        } catch (IOException unreadable) {
            return null;
        }
    }

    public static void put(String profileId, String password) {
        if (profileId != null && password != null) {
            PASSWORDS.put(profileId, password);
        }
    }

    /** Oublie le mot de passe de la session (le coffre n'est pas touché). */
    public static void forget(String profileId) {
        if (profileId != null) {
            PASSWORDS.remove(profileId);
        }
    }

    public static void forgetAll() {
        PASSWORDS.clear();
        SecretVault v = vault;
        if (v != null) {
            v.lock();
        }
    }

    /** Vrai si un mot de passe est enregistré dans le coffre pour ce profil. */
    public static boolean hasStored(String profileId) {
        try {
            return vault().has(profileId);
        } catch (IOException unreadable) {
            return false;
        }
    }

    /** Supprime le mot de passe enregistré (le coffre peut rester verrouillé). */
    public static void forgetStored(String profileId) {
        try {
            vault().remove(profileId);
        } catch (IOException unreadable) {
            // rien à supprimer si le coffre est illisible
        }
    }

    public static synchronized SecretVault vault() throws IOException {
        if (vault == null) {
            vault = new SecretVault(ConfigDirs.defaultDir().resolve(SecretVault.FILE_NAME));
        }
        return vault;
    }

    /** Fenêtre qui demande la phrase secrète ; branchée par l'interface graphique. */
    public static void setUnlocker(BooleanSupplier ask) {
        unlocker = ask;
    }

    /** Pour les tests : remplace le coffre. */
    static synchronized void useVault(SecretVault replacement) {
        vault = replacement;
    }
}
