package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import java.util.UUID;

/**
 * Profil enregistré d'un serveur. Il n'a volontairement AUCUN champ de mot de passe : le mot de passe n'existe qu'en
 * mémoire ({@link SessionSecrets}) et n'est jamais écrit.
 */
public final class ServerProfile {
    public String id = UUID.randomUUID().toString();
    public String name = "";
    public String host = "";
    public String user = "";
    /** {@code null} si la génération n'est pas reconnue par cette version. */
    public Generation generation;
    /** Empreinte SHA-256 épinglée (hexadécimal minuscule), ou {@code null} (LO100 : pas de TLS). */
    public String pinnedCertSha256;
    /** Disposition du clavier distant ({@code AZERTY} ou {@code QWERTY}), mémorisée par serveur. */
    public String keyboard = HostKeyboard.AZERTY.name();
    public boolean invertMouseY;
    /** Mode d'affichage local de la console ({@code FIT}, {@code NATIVE}, {@code LARGE}, {@code DOUBLE}), par serveur. */
    public String zoom = "FIT";
    /** Courbe d'accélération mesurée du pointeur distant (texte {@code MouseCalibration}), ou vide : non calibrée. */
    public String mouseCalibration = "";
    /** Vrai : souris relative même si le contrôleur sait faire de l'absolu (hôte qui ne suit pas le pointeur absolu). */
    public boolean mouseRelative;

    public ServerProfile copy() {
        ServerProfile p = new ServerProfile();
        p.id = id;
        p.name = name;
        p.host = host;
        p.user = user;
        p.generation = generation;
        p.pinnedCertSha256 = pinnedCertSha256;
        p.keyboard = keyboard;
        p.invertMouseY = invertMouseY;
        p.zoom = zoom;
        p.mouseCalibration = mouseCalibration;
        p.mouseRelative = mouseRelative;
        return p;
    }

    /** Copie utilisable par le cœur, avec le mot de passe fourni (jamais mémorisé dans le profil). */
    public IloServer toServer(String password) {
        IloServer s = new IloServer();
        s.id = id;
        s.name = name;
        s.host = host;
        s.user = user;
        s.password = password;
        s.pinnedCertSha256 = pinnedCertSha256;
        s.generation = generation;
        return s;
    }

    public static ServerProfile from(IloServer s) {
        ServerProfile p = new ServerProfile();
        if (s.id != null && !s.id.isEmpty()) {
            p.id = s.id;
        }
        p.name = s.name == null ? "" : s.name;
        p.host = s.host == null ? "" : s.host;
        p.user = s.user == null ? "" : s.user;
        p.generation = s.generation;
        p.pinnedCertSha256 = s.pinnedCertSha256;
        return p;
    }

    public HostKeyboard hostKeyboard() {
        return HostKeyboard.parse(keyboard);
    }

    @Override
    public String toString() {
        return name.isEmpty() ? host : name;
    }
}
