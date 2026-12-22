package eu.lerenard.ilo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/** Lecture tolérante des réponses RIBCL (DOM) : noms insensibles à la casse, éléments inconnus ignorés. */
final class SecDom {
    private SecDom() {
    }

    /** Premier descendant (ou la racine elle-même) dont le nom correspond à l'un des noms, ou null. */
    static Element first(Element root, String... tags) {
        if (root == null) {
            return null;
        }
        NodeList all = root.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Element e = (Element) all.item(i);
            for (String t : tags) {
                if (e.getTagName().equalsIgnoreCase(t)) {
                    return e;
                }
            }
        }
        return null;
    }

    /** Tous les descendants portant ce nom, dans l'ordre du document. */
    static List<Element> all(Element root, String tag) {
        List<Element> out = new ArrayList<>();
        if (root == null) {
            return out;
        }
        NodeList all = root.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Element e = (Element) all.item(i);
            if (e.getTagName().equalsIgnoreCase(tag)) {
                out.add(e);
            }
        }
        return out;
    }

    /** Enfants directs de type élément. */
    static List<Element> children(Element parent) {
        List<Element> out = new ArrayList<>();
        if (parent == null) {
            return out;
        }
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE) {
                out.add((Element) n);
            }
        }
        return out;
    }

    /** Valeur d'un attribut sans tenir compte de la casse ; chaîne vide s'il est absent. */
    static String attr(Element e, String name) {
        if (e == null) {
            return "";
        }
        NamedNodeMap m = e.getAttributes();
        for (int i = 0; i < m.getLength(); i++) {
            Node a = m.item(i);
            if (a.getNodeName().equalsIgnoreCase(name)) {
                return a.getNodeValue() == null ? "" : a.getNodeValue().trim();
            }
        }
        return "";
    }

    static boolean hasAttr(Element e, String name) {
        if (e == null) {
            return false;
        }
        NamedNodeMap m = e.getAttributes();
        for (int i = 0; i < m.getLength(); i++) {
            if (m.item(i).getNodeName().equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    /** Attribut {@code VALUE} de l'élément, ou à défaut son texte. */
    static String value(Element e) {
        if (e == null) {
            return "";
        }
        if (hasAttr(e, "VALUE")) {
            return attr(e, "VALUE");
        }
        return text(e);
    }

    static String text(Element e) {
        if (e == null) {
            return "";
        }
        String t = e.getTextContent();
        return t == null ? "" : t.trim();
    }

    /** Valeur du premier descendant portant ce nom, ou {@code ""}. */
    static String valueOf(Element root, String tag) {
        return value(first(root, tag));
    }

    /**
     * Enfants directs sous forme nom → valeur. Un enfant qui n'a pas d'attribut {@code VALUE} mais d'autres
     * attributs est rendu sous la forme {@code ATTR=val ATTR=val}.
     */
    static Map<String, String> values(Element parent) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Element c : children(parent)) {
            out.put(c.getTagName(), summary(c));
        }
        return out;
    }

    /** Résumé d'un élément : sa valeur, ou la liste de ses attributs, ou son texte. */
    static String summary(Element c) {
        if (hasAttr(c, "VALUE")) {
            return attr(c, "VALUE");
        }
        NamedNodeMap m = c.getAttributes();
        if (m.getLength() > 0) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < m.getLength(); i++) {
                if (b.length() > 0) {
                    b.append(' ');
                }
                b.append(m.item(i).getNodeName()).append('=').append(m.item(i).getNodeValue().trim());
            }
            return b.toString();
        }
        return text(c);
    }

    /** Vrai pour {@code Y}, {@code Yes}, {@code ON}, {@code TRUE}, {@code Enabled}, {@code 1}. */
    static boolean yes(String v) {
        if (v == null) {
            return false;
        }
        String s = v.trim().toLowerCase();
        return s.equals("y") || s.equals("yes") || s.equals("on") || s.equals("true") || s.equals("enabled")
                || s.equals("1");
    }

    /** Vrai pour {@code Y/N/Yes/No/ON/OFF/Enabled/Disabled/true/false}. */
    static boolean isBoolean(String v) {
        if (v == null) {
            return false;
        }
        String s = v.trim().toLowerCase();
        return s.equals("y") || s.equals("n") || s.equals("yes") || s.equals("no") || s.equals("true")
                || s.equals("false") || s.equals("enabled") || s.equals("disabled");
    }

    /** XML indenté de tous les enfants de {@code root} (racine factice des réponses RIBCL). */
    static String dumpChildren(Element root) {
        StringBuilder b = new StringBuilder();
        for (Node n = root == null ? null : root.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE) {
                dump((Element) n, 0, b);
            }
        }
        return b.toString();
    }

    private static void dump(Element e, int depth, StringBuilder b) {
        indent(b, depth);
        b.append('<').append(e.getTagName());
        NamedNodeMap m = e.getAttributes();
        for (int i = 0; i < m.getLength(); i++) {
            b.append(' ').append(m.item(i).getNodeName()).append("=\"").append(escape(m.item(i).getNodeValue()))
                    .append('"');
        }
        List<Element> kids = children(e);
        String text = kids.isEmpty() ? text(e) : "";
        if (kids.isEmpty() && text.isEmpty()) {
            b.append("/>\n");
            return;
        }
        b.append('>');
        if (kids.isEmpty()) {
            b.append(escape(text)).append("</").append(e.getTagName()).append(">\n");
            return;
        }
        b.append('\n');
        for (Element k : kids) {
            dump(k, depth + 1, b);
        }
        indent(b, depth);
        b.append("</").append(e.getTagName()).append(">\n");
    }

    private static void indent(StringBuilder b, int depth) {
        for (int i = 0; i < depth; i++) {
            b.append("  ");
        }
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
