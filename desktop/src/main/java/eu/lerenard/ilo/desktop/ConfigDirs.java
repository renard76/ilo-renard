package eu.lerenard.ilo.desktop;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Map;

/** Dossier de configuration de l'utilisateur : {@code %APPDATA%\iLO Renard} (Windows) ou {@code ~/.config/ilo-renard}. */
public final class ConfigDirs {
    private ConfigDirs() {
    }

    /** Dossier pour le système courant. */
    public static Path defaultDir() {
        return resolve(System.getProperty("os.name", ""), System.getenv(), System.getProperty("user.home", "."));
    }

    /** Résolution pure (testable) à partir du nom du système, de l'environnement et du dossier personnel. */
    public static Path resolve(String osName, Map<String, String> env, String userHome) {
        boolean windows = osName != null && osName.toLowerCase(Locale.ROOT).startsWith("windows");
        if (windows) {
            String appData = env.get("APPDATA");
            Path base = appData != null && !appData.isEmpty()
                    ? Paths.get(appData)
                    : Paths.get(userHome, "AppData", "Roaming");
            return base.resolve("iLO Renard");
        }
        String xdg = env.get("XDG_CONFIG_HOME");
        Path base = xdg != null && !xdg.isEmpty() && Paths.get(xdg).isAbsolute()
                ? Paths.get(xdg)
                : Paths.get(userHome, ".config");
        return base.resolve("ilo-renard");
    }
}
