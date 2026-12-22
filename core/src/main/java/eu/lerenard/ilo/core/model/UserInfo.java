package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.w3c.dom.Element;

/** Compte utilisateur local de l'iLO (mot de passe jamais renvoyé par l'iLO). */
public final class UserInfo {
    private final String name;
    private final String login;
    private final Boolean admin;
    private final Boolean remoteConsole;
    private final Boolean resetServer;
    private final Boolean virtualMedia;
    private final Boolean configIlo;
    private final Boolean loginPriv;

    private UserInfo(Element e) {
        this.name = field(e, "USER_NAME");
        this.login = field(e, "USER_LOGIN");
        this.admin = Xml.bool(field(e, "ADMIN_PRIV"));
        this.remoteConsole = Xml.bool(field(e, "REMOTE_CONS_PRIV"));
        this.resetServer = Xml.bool(field(e, "RESET_SERVER_PRIV"));
        this.virtualMedia = Xml.bool(field(e, "VIRTUAL_MEDIA_PRIV"));
        String cfg = field(e, "CONFIG_ILO_PRIV");
        if (cfg == null) {
            cfg = field(e, "CONFIG_RILO_PRIV");
        }
        this.configIlo = Xml.bool(cfg);
        this.loginPriv = Xml.bool(field(e, "LOGIN_PRIV"));
    }

    /** Valeur en attribut ({@code ADMIN_PRIV="Y"}) ou en élément ({@code <ADMIN_PRIV value="Y"/>}). */
    private static String field(Element e, String name) {
        if (Xml.hasAttr(e, name)) {
            return Xml.attr(e, name).trim();
        }
        Element c = Xml.child(e, name);
        if (c != null && Xml.hasAttr(c, "VALUE")) {
            return Xml.attr(c, "VALUE").trim();
        }
        return null;
    }

    /** Nom affiché. */
    public String name() {
        return name == null ? "" : name;
    }

    /** Identifiant de connexion. */
    public String login() {
        return login == null ? "" : login;
    }

    /** Administrer les comptes. */
    public Boolean admin() {
        return admin;
    }

    public Boolean remoteConsole() {
        return remoteConsole;
    }

    public Boolean resetServer() {
        return resetServer;
    }

    public Boolean virtualMedia() {
        return virtualMedia;
    }

    /** Configurer les réglages iLO. */
    public Boolean configIlo() {
        return configIlo;
    }

    /** Droit de connexion, si l'iLO le renvoie ; sinon {@code null}. */
    public Boolean loginPriv() {
        return loginPriv;
    }

    /** {@code GET_ALL_USER_INFO} : tous les comptes. */
    public static List<UserInfo> parseAll(RibclResult r) throws CommandFailedException {
        Element root = Xml.require(r, "GET_ALL_USER_INFO");
        List<UserInfo> out = new ArrayList<>();
        for (Element e : Xml.children(root, "GET_USER")) {
            out.add(new UserInfo(e));
        }
        return Collections.unmodifiableList(out);
    }

    /** {@code GET_USER} : un compte. */
    public static UserInfo parse(RibclResult r) throws CommandFailedException {
        return new UserInfo(Xml.require(r, "GET_USER"));
    }

    /** {@code GET_ALL_USERS} : identifiants des comptes (les emplacements vides sont ignorés). */
    public static List<String> parseLogins(RibclResult r) throws CommandFailedException {
        Element root = Xml.require(r, "GET_ALL_USERS");
        List<String> out = new ArrayList<>();
        for (Element e : Xml.children(root, "USER_LOGIN")) {
            String v = Xml.attr(e, "VALUE").trim();
            if (!v.isEmpty()) {
                out.add(v);
            }
        }
        return Collections.unmodifiableList(out);
    }
}
