package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.Map;

/**
 * Réglages généraux de l'iLO ({@code GET_GLOBAL_SETTINGS}) : délai de session, ports, SSH, Telnet,
 * F8, console série. Les accesseurs renvoient {@code null} quand l'iLO ne connaît pas le réglage
 * (Telnet et nombreuses options de capture n'existent que chez l'iLO 2). Tout le reste est dans
 * {@link #all()}.
 */
public final class GlobalSettings {
    private final ValueMap map;

    private GlobalSettings(ValueMap map) {
        this.map = map;
    }

    /** Délai d'inactivité en minutes (0 = jamais). */
    public Integer sessionTimeoutMinutes() {
        return map.integer("SESSION_TIMEOUT");
    }

    /** Fonctionnalité iLO activée (iLO 2 et iLO 3). */
    public Boolean iloFunctionalityEnabled() {
        return map.bool("ILO_FUNCT_ENABLED");
    }

    public Boolean f8PromptEnabled() {
        return map.bool("F8_PROMPT_ENABLED");
    }

    public Boolean f8LoginRequired() {
        return map.bool("F8_LOGIN_REQUIRED");
    }

    public Integer httpPort() {
        return map.integer("HTTP_PORT");
    }

    public Integer httpsPort() {
        return map.integer("HTTPS_PORT");
    }

    /** Port de la console distante (23 sur iLO 2, 17990 sur iLO 3). */
    public Integer remoteConsolePort() {
        return map.integer("REMOTE_CONSOLE_PORT");
    }

    public Integer virtualMediaPort() {
        return map.integer("VIRTUAL_MEDIA_PORT");
    }

    public Integer sshPort() {
        return map.integer("SSH_PORT");
    }

    public Boolean sshEnabled() {
        return map.bool("SSH_STATUS");
    }

    /** Telnet (iLO 2 seulement). */
    public Boolean telnetEnabled() {
        return map.bool("TELNET_ENABLE");
    }

    /** Texte reçu, par exemple {@code Enabled-Authentication Required}. */
    public String serialCliStatus() {
        return map.get("SERIAL_CLI_STATUS");
    }

    public String serialCliSpeed() {
        return map.get("SERIAL_CLI_SPEED");
    }

    public Integer minPasswordLength() {
        return map.integer("MIN_PASSWORD");
    }

    public String authenticationFailureLogging() {
        return map.get("AUTHENTICATION_FAILURE_LOGGING");
    }

    public Boolean rbsuPostIp() {
        return map.bool("RBSU_POST_IP");
    }

    public Boolean enforceAes() {
        return map.bool("ENFORCE_AES");
    }

    /** Tous les éléments {@code NOM → VALUE} reçus. */
    public Map<String, String> all() {
        return map.values();
    }

    public static GlobalSettings parse(RibclResult r) throws CommandFailedException {
        return new GlobalSettings(ValueMap.parse(r, "GET_GLOBAL_SETTINGS"));
    }
}
