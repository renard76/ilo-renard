package eu.lerenard.ilo.core.catalog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Champ d'une commande RIBCL : attribut XML de la commande ou élément enfant {@code <NOM value=".."/>}.
 * Sert à générer un formulaire et à construire le XML.
 */
public final class CatalogAttribute {

    /** Nature du champ, pour le widget du formulaire. */
    public enum Type {
        /** Texte libre sur une ligne. */
        TEXT,
        /** Oui / Non ({@code Yes}/{@code No}). */
        BOOL,
        /** Entier. */
        INT,
        /** Valeur parmi {@link #values()}. */
        ENUM,
        /**
         * Élément enfant portant lui-même des attributs ({@link #attributes()}), par exemple
         * {@code <PWRALERT TYPE=".."/>}.
         */
        GROUP;

        static Type parse(String s) {
            return valueOf(s.toUpperCase(Locale.ROOT));
        }
    }

    private final String name;
    private final String xmlName;
    private final Type type;
    private final List<String> values;
    private final boolean secret;
    private final boolean required;
    private final String titleFr;
    private final List<CatalogAttribute> attributes;

    private CatalogAttribute(
            String name,
            String xmlName,
            Type type,
            List<String> values,
            boolean secret,
            boolean required,
            String titleFr,
            List<CatalogAttribute> attributes) {
        this.name = name;
        this.xmlName = xmlName;
        this.type = type;
        this.values = Collections.unmodifiableList(new ArrayList<>(values));
        this.secret = secret;
        this.required = required;
        this.titleFr = titleFr;
        this.attributes = Collections.unmodifiableList(new ArrayList<>(attributes));
    }

    /** Clé du champ dans la table de valeurs de {@link CatalogCommand#buildBlock}. */
    public String name() {
        return name;
    }

    /** Nom réel de l'attribut ou de l'élément dans le XML (par défaut {@link #name()}). */
    public String xmlName() {
        return xmlName;
    }

    public Type type() {
        return type;
    }

    /** Valeurs permises (type {@link Type#ENUM}), sinon vide. */
    public List<String> values() {
        return values;
    }

    /** Vrai si la valeur est un secret (champ masqué, jamais journalisé). */
    public boolean secret() {
        return secret;
    }

    public boolean required() {
        return required;
    }

    /** Libellé français, {@code null} s'il n'y en a pas (afficher {@link #name()}). */
    public String titleFr() {
        return titleFr;
    }

    /** Attributs d'un champ {@link Type#GROUP}. */
    public List<CatalogAttribute> attributes() {
        return attributes;
    }

    private static final Set<String> ALLOWED = new HashSet<>(Arrays.asList(
            "name", "xml_name", "type", "values", "secret", "required", "title_fr", "attributes"));

    static CatalogAttribute fromJson(Map<String, Object> m, String where) {
        String name = Json.str(m, "name", where, true);
        String here = where + "/" + name;
        for (String k : m.keySet()) {
            if (!ALLOWED.contains(k)) {
                throw new IllegalArgumentException(here + " : champ inconnu \"" + k + "\"");
            }
        }
        Type type = Type.parse(Json.str(m, "type", here, true));
        List<String> values = Json.strList(m, "values", here);
        if (type == Type.ENUM && values.isEmpty()) {
            throw new IllegalArgumentException(here + " : type enum sans values");
        }
        if (type != Type.ENUM && !values.isEmpty()) {
            throw new IllegalArgumentException(here + " : values réservé au type enum");
        }
        List<CatalogAttribute> attrs = new ArrayList<>();
        Object a = m.get("attributes");
        if (a != null) {
            if (type != Type.GROUP) {
                throw new IllegalArgumentException(here + " : attributes réservé au type group");
            }
            for (Object o : Json.list(a, here + "/attributes")) {
                attrs.add(fromJson(Json.obj(o, here + "/attributes"), here));
            }
        }
        if (type == Type.GROUP && attrs.isEmpty()) {
            throw new IllegalArgumentException(here + " : group sans attributes");
        }
        String xml = Json.optStr(m, "xml_name", here);
        return new CatalogAttribute(
                name,
                xml == null ? name : xml,
                type,
                values,
                Json.bool(m, "secret", here),
                Json.bool(m, "required", here),
                Json.optStr(m, "title_fr", here),
                attrs);
    }
}
