package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Element;

/**
 * Lecture générique d'un élément de réponse dont les enfants sont {@code <NOM VALUE="…"/>} ou portent
 * des attributs libres ({@code <STATIC_ROUTE_1 DEST=".." GATEWAY=".."/>}). Sert aux rubriques sans
 * classe dédiée (annuaire, SSO, 2FA, raccourcis clavier, langue, bannière, FIPS…). Les éléments
 * inconnus sont conservés, jamais refusés.
 */
public final class ValueMap {

    /** Un élément enfant : nom, attributs et texte. */
    public static final class Entry {
        private final String tag;
        private final Map<String, String> attributes;
        private final String text;

        Entry(String tag, Map<String, String> attributes, String text) {
            this.tag = tag;
            this.attributes = Collections.unmodifiableMap(attributes);
            this.text = text;
        }

        public String tag() {
            return tag;
        }

        /** Attributs dans l'ordre du document (noms tels que reçus). */
        public Map<String, String> attributes() {
            return attributes;
        }

        /** Texte contenu, vide si aucun. */
        public String text() {
            return text;
        }

        /** Attribut sans tenir compte de la casse, ou {@code null}. */
        public String attribute(String name) {
            for (Map.Entry<String, String> e : attributes.entrySet()) {
                if (e.getKey().equalsIgnoreCase(name)) {
                    return e.getValue();
                }
            }
            return null;
        }
    }

    private final String root;
    private final Map<String, String> attributes;
    private final List<Entry> entries;
    private final Map<String, String> values;

    private ValueMap(String root, Map<String, String> attributes, List<Entry> entries) {
        this.root = root;
        this.attributes = Collections.unmodifiableMap(attributes);
        this.entries = Collections.unmodifiableList(entries);
        Map<String, String> v = new LinkedHashMap<>();
        for (Entry e : entries) {
            String val = e.attribute("VALUE");
            if (val != null && !v.containsKey(e.tag())) {
                v.put(e.tag(), val.trim());
            }
        }
        this.values = Collections.unmodifiableMap(v);
    }

    /** Analyse l'élément {@code rootTag} de la réponse ; échoue sur statut d'erreur ou élément absent. */
    public static ValueMap parse(RibclResult r, String rootTag) throws CommandFailedException {
        return of(Xml.require(r, rootTag));
    }

    static ValueMap of(Element root) {
        List<Entry> entries = new ArrayList<>();
        for (Element c : Xml.children(root)) {
            entries.add(new Entry(c.getTagName(), attrs(c), c.getTextContent() == null ? "" : c.getTextContent().trim()));
        }
        return new ValueMap(root.getTagName(), attrs(root), entries);
    }

    private static Map<String, String> attrs(Element e) {
        Map<String, String> m = new LinkedHashMap<>();
        org.w3c.dom.NamedNodeMap nm = e.getAttributes();
        for (int i = 0; i < nm.getLength(); i++) {
            m.put(nm.item(i).getNodeName(), nm.item(i).getNodeValue());
        }
        return m;
    }

    public String rootTag() {
        return root;
    }

    /** Attributs de l'élément racine ({@code <GET_LANGUAGE LANG_ID=".." LANGUAGE=".."/>}). */
    public Map<String, String> rootAttributes() {
        return attributes;
    }

    /** Tous les enfants, dans l'ordre. */
    public List<Entry> entries() {
        return entries;
    }

    /** Premier enfant portant ce nom, ou {@code null}. */
    public Entry entry(String tag) {
        for (Entry e : entries) {
            if (e.tag().equals(tag)) {
                return e;
            }
        }
        return null;
    }

    /** Tous les enfants portant ce nom (éléments répétés, par exemple les rôles SSO). */
    public List<Entry> entries(String tag) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (e.tag().equals(tag)) {
                out.add(e);
            }
        }
        return out;
    }

    /** Valeur {@code VALUE} par nom d'enfant (premier en cas de répétition). */
    public Map<String, String> values() {
        return values;
    }

    /** Valeur {@code VALUE} de l'enfant, ou {@code null}. */
    public String get(String tag) {
        return values.get(tag);
    }

    public String get(String tag, String def) {
        String v = values.get(tag);
        return v == null ? def : v;
    }

    /** Valeur booléenne (Y/N, Yes/No…) ou {@code null} si absente ou non reconnue. */
    public Boolean bool(String tag) {
        return Xml.bool(values.get(tag));
    }

    /** Début entier de la valeur, ou {@code null}. */
    public Integer integer(String tag) {
        return Xml.integer(values.get(tag));
    }
}
