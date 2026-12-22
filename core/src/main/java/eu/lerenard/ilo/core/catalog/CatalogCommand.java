package eu.lerenard.ilo.core.catalog;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.ribcl.RibclClient;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Une commande RIBCL du catalogue : où elle s'écrit, ses champs, ses générations, sa dangerosité.
 * Le catalogue couvre les lectures et les petites options d'écriture (alimentation, UID, régulateur
 * de puissance, démarrage automatique, amorçage, média virtuel par URL) ; l'administration de l'iLO
 * est hors périmètre de l'application.
 */
public final class CatalogCommand {

    /** Niveau de confirmation exigé avant l'envoi. */
    public enum Danger {
        /** Lecture : sans effet. */
        NONE,
        /** Écriture de configuration : confirmation simple. */
        CONFIRM,
        /** Alimentation ou reset du serveur : double confirmation. */
        DESTRUCTIVE
    }

    private final String block;
    private final String mode;
    private final String name;
    private final String titleFr;
    private final Set<Generation> generations;
    private final Set<Generation> verified;
    private final Danger danger;
    private final List<CatalogAttribute> attributes;
    private final List<CatalogAttribute> children;
    private final String notes;

    private CatalogCommand(
            String block,
            String mode,
            String name,
            String titleFr,
            Set<Generation> generations,
            Set<Generation> verified,
            Danger danger,
            List<CatalogAttribute> attributes,
            List<CatalogAttribute> children,
            String notes) {
        this.block = block;
        this.mode = mode;
        this.name = name;
        this.titleFr = titleFr;
        this.generations = Collections.unmodifiableSet(generations);
        this.verified = Collections.unmodifiableSet(verified);
        this.danger = danger;
        this.attributes = Collections.unmodifiableList(attributes);
        this.children = Collections.unmodifiableList(children);
        this.notes = notes;
    }

    /** Bloc englobant : {@code SERVER_INFO}, {@code RIB_INFO}, {@code USER_INFO}, {@code DIR_INFO}, … */
    public String block() {
        return block;
    }

    /** {@code read} ou {@code write} : valeur de l'attribut {@code MODE} du bloc. */
    public String mode() {
        return mode;
    }

    public boolean isWrite() {
        return "write".equals(mode);
    }

    public String name() {
        return name;
    }

    public String titleFr() {
        return titleFr;
    }

    /** Générations où la commande existe (guides HP et mesures sur les serveurs de test). */
    public Set<Generation> generations() {
        return generations;
    }

    /** Générations où la lecture a été exécutée avec succès sur le serveur de test. */
    public Set<Generation> verified() {
        return verified;
    }

    public boolean supports(Generation g) {
        return generations.contains(g);
    }

    public Danger danger() {
        return danger;
    }

    /** Attributs XML de l'élément de la commande. */
    public List<CatalogAttribute> attributes() {
        return attributes;
    }

    /** Éléments enfants de la commande. */
    public List<CatalogAttribute> children() {
        return children;
    }

    /** Remarque libre (mesures, particularités), ou {@code null}. */
    public String notes() {
        return notes;
    }

    /** Clé d'unicité {@code BLOC/NOM/mode}. */
    public String key() {
        return block + "/" + name + "/" + mode;
    }

    /**
     * Construit le bloc RIBCL {@code <BLOC MODE="…"><NOM …>…</NOM></BLOC>} (sans {@code RIBCL} ni
     * {@code LOGIN}, ajoutés par {@link RibclClient}).
     *
     * <p>Les clés de {@code values} sont les {@link CatalogAttribute#name()} ; les attributs d'un
     * champ de type {@code GROUP} s'écrivent {@code CHAMP.ATTRIBUT}. Les valeurs vides sont omises ;
     * un champ obligatoire absent ou une valeur hors liste lève {@link IllegalArgumentException}.
     */
    public String buildBlock(Map<String, String> values) {
        StringBuilder inner = new StringBuilder();
        for (CatalogAttribute c : children) {
            appendChild(inner, c, values);
        }
        StringBuilder el = new StringBuilder();
        el.append('<').append(name);
        for (CatalogAttribute a : attributes) {
            String v = clean(values.get(a.name()));
            if (v == null) {
                if (a.required()) {
                    throw new IllegalArgumentException("Champ obligatoire manquant : " + a.name());
                }
                continue;
            }
            appendAttribute(el, a.xmlName(), check(a, v));
        }
        if (inner.length() == 0) {
            el.append("/>");
        } else {
            el.append('>').append(inner).append("</").append(name).append('>');
        }
        return "<" + block + " MODE=\"" + mode + "\">" + el + "</" + block + ">";
    }

    private static void appendAttribute(StringBuilder out, String name, String value) {
        out.append(' ').append(name).append("=\"").append(RibclClient.escape(value)).append('"');
    }

    private static void appendChild(StringBuilder out, CatalogAttribute c, Map<String, String> values) {
        if (c.type() == CatalogAttribute.Type.GROUP) {
            StringBuilder attrs = new StringBuilder();
            boolean any = false;
            for (CatalogAttribute a : c.attributes()) {
                String v = clean(values.get(c.name() + "." + a.name()));
                if (v == null) {
                    continue;
                }
                any = true;
                appendAttribute(attrs, a.xmlName(), check(a, v));
            }
            if (any) {
                out.append('<').append(c.xmlName()).append(attrs).append("/>");
            }
            return;
        }
        String v = clean(values.get(c.name()));
        if (v == null) {
            if (c.required()) {
                throw new IllegalArgumentException("Champ obligatoire manquant : " + c.name());
            }
            return;
        }
        out.append('<').append(c.xmlName()).append(" value=\"").append(RibclClient.escape(check(c, v))).append("\"/>");
    }

    private static String clean(String v) {
        return v == null || v.trim().isEmpty() ? null : v;
    }

    private static final Set<String> YES = new HashSet<>(Arrays.asList("yes", "y", "true", "t", "1"));
    private static final Set<String> NO = new HashSet<>(Arrays.asList("no", "n", "false", "f", "0"));

    private static String check(CatalogAttribute a, String v) {
        switch (a.type()) {
            case ENUM:
                for (String allowed : a.values()) {
                    if (allowed.equalsIgnoreCase(v.trim())) {
                        return allowed;
                    }
                }
                throw new IllegalArgumentException(a.name() + " : valeur \"" + v + "\" hors de " + a.values());
            case BOOL:
                String l = v.trim().toLowerCase(Locale.ROOT);
                if (!YES.contains(l) && !NO.contains(l)) {
                    throw new IllegalArgumentException(a.name() + " : oui/non attendu, reçu \"" + v + "\"");
                }
                return v.trim();
            case INT:
                try {
                    Long.parseLong(v.trim());
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException(a.name() + " : entier attendu, reçu \"" + v + "\"");
                }
                return v.trim();
            default:
                return v;
        }
    }

    private static final Set<String> ALLOWED = new HashSet<>(Arrays.asList(
            "block", "mode", "name", "title_fr", "generations", "verified", "danger", "attributes", "children",
            "notes"));

    static CatalogCommand fromJson(Map<String, Object> m, int index) {
        String where = "commands[" + index + "]";
        String block = Json.str(m, "block", where, true);
        String name = Json.str(m, "name", where, true);
        where = block + "/" + name;
        String mode = Json.str(m, "mode", where, true);
        if (!mode.equals("read") && !mode.equals("write")) {
            throw new IllegalArgumentException(where + " : mode doit valoir read ou write");
        }
        for (String k : m.keySet()) {
            if (!ALLOWED.contains(k)) {
                throw new IllegalArgumentException(where + " : champ inconnu \"" + k + "\"");
            }
        }
        Danger danger;
        try {
            danger = Danger.valueOf(Json.str(m, "danger", where, true).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(where + " : danger inconnu");
        }
        if (mode.equals("read") && danger != Danger.NONE) {
            throw new IllegalArgumentException(where + " : une lecture doit avoir danger none");
        }
        if (mode.equals("write") && danger == Danger.NONE) {
            throw new IllegalArgumentException(where + " : une écriture ne peut pas avoir danger none");
        }
        Set<Generation> gens = Json.generations(m.get("generations"), where);
        Set<Generation> verified = EnumSet.noneOf(Generation.class);
        if (m.get("verified") != null) {
            verified = Json.generations(m.get("verified"), where + "/verified");
            if (!mode.equals("read")) {
                throw new IllegalArgumentException(where + " : seule une lecture peut être verified");
            }
            if (!gens.containsAll(verified)) {
                throw new IllegalArgumentException(where + " : verified hors de generations");
            }
        }
        List<CatalogAttribute> attrs = new ArrayList<>();
        if (m.get("attributes") != null) {
            for (Object o : Json.list(m.get("attributes"), where + "/attributes")) {
                attrs.add(CatalogAttribute.fromJson(Json.obj(o, where + "/attributes"), where));
            }
        }
        List<CatalogAttribute> children = new ArrayList<>();
        if (m.get("children") != null) {
            for (Object o : Json.expandRepeat(Json.list(m.get("children"), where + "/children"), where + "/children")) {
                children.add(CatalogAttribute.fromJson(Json.obj(o, where + "/children"), where));
            }
        }
        Set<String> seen = new HashSet<>();
        for (CatalogAttribute a : attrs) {
            if (!seen.add(a.name())) {
                throw new IllegalArgumentException(where + " : attribut dupliqué " + a.name());
            }
        }
        // Attributs et enfants partagent la même table de valeurs : aucun nom en commun.
        for (CatalogAttribute c : children) {
            if (!seen.add(c.name())) {
                throw new IllegalArgumentException(where + " : " + c.name() + " dupliqué ou à la fois attribut et enfant");
            }
        }
        return new CatalogCommand(
                block,
                mode,
                name,
                Json.str(m, "title_fr", where, true),
                gens,
                verified,
                danger,
                attrs,
                children,
                Json.optStr(m, "notes", where));
    }
}
