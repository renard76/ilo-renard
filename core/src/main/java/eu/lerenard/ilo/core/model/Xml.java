package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/** Aides d'extraction DOM tolérantes : les iLO mélangent {@code VALUE} et {@code value}. */
final class Xml {
    private Xml() {
    }

    /**
     * Échoue avec {@link CommandFailedException} si la réponse porte un statut d'erreur, sinon renvoie
     * le premier descendant {@code tag} des données, ou lève si l'élément est absent.
     */
    static Element require(RibclResult r, String tag) throws CommandFailedException {
        failIfError(r);
        Element e = r.first(tag);
        if (e == null) {
            throw new CommandFailedException(null, Messages.t("core.model.element_missing", tag));
        }
        return e;
    }

    /** Comme {@link #require} pour la première balise présente parmi {@code tags} (iLO 2 et iLO 3 diffèrent). */
    static Element requireAny(RibclResult r, String... tags) throws CommandFailedException {
        failIfError(r);
        for (String tag : tags) {
            Element e = r.first(tag);
            if (e != null) {
                return e;
            }
        }
        throw new CommandFailedException(null, Messages.t("core.model.element_missing", tags[0]));
    }

    static void failIfError(RibclResult r) throws CommandFailedException {
        RibclResult.Status s = r.error();
        if (s != null) {
            throw new CommandFailedException(s.code, s.message);
        }
    }

    /** Attribut sans tenir compte de la casse du nom ; chaîne vide si absent. */
    static String attr(Element e, String name) {
        if (e.hasAttribute(name)) {
            return e.getAttribute(name);
        }
        NamedNodeMap m = e.getAttributes();
        for (int i = 0; i < m.getLength(); i++) {
            Node n = m.item(i);
            if (n.getNodeName().equalsIgnoreCase(name)) {
                return n.getNodeValue();
            }
        }
        return "";
    }

    static boolean hasAttr(Element e, String name) {
        if (e.hasAttribute(name)) {
            return true;
        }
        NamedNodeMap m = e.getAttributes();
        for (int i = 0; i < m.getLength(); i++) {
            if (m.item(i).getNodeName().equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    /** Enfants éléments directs. */
    static List<Element> children(Element parent) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE) {
                out.add((Element) n);
            }
        }
        return out;
    }

    /** Enfants éléments directs portant ce nom. */
    static List<Element> children(Element parent, String tag) {
        List<Element> out = new ArrayList<>();
        for (Element c : children(parent)) {
            if (c.getTagName().equals(tag)) {
                out.add(c);
            }
        }
        return out;
    }

    static Element child(Element parent, String tag) {
        for (Element c : children(parent)) {
            if (c.getTagName().equals(tag)) {
                return c;
            }
        }
        return null;
    }

    /** Valeur de l'attribut {@code VALUE} de l'enfant {@code tag}, ou {@code null} s'il manque. */
    static String value(Element parent, String tag) {
        Element c = child(parent, tag);
        if (c == null || !hasAttr(c, "VALUE")) {
            return null;
        }
        return attr(c, "VALUE").trim();
    }

    /** Idem {@link #value} avec valeur par défaut. */
    static String value(Element parent, String tag, String def) {
        String v = value(parent, tag);
        return v == null ? def : v;
    }

    /** Texte de l'enfant {@code tag} sans guillemets ni espaces ({@code "2"} devient {@code 2}). */
    static String text(Element parent, String tag) {
        Element c = child(parent, tag);
        if (c == null) {
            return null;
        }
        String t = c.getTextContent();
        if (t == null) {
            return null;
        }
        t = t.trim();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            t = t.substring(1, t.length() - 1);
        }
        return t.trim();
    }

    /** Y/Yes/True/1/Enabled → vrai ; N/No/False/0/Disabled → faux ; autre ou absent → {@code null}. */
    static Boolean bool(String v) {
        if (v == null) {
            return null;
        }
        switch (v.trim().toLowerCase(Locale.ROOT)) {
            case "y":
            case "yes":
            case "true":
            case "t":
            case "1":
            case "on":
            case "enabled":
                return Boolean.TRUE;
            case "n":
            case "no":
            case "false":
            case "f":
            case "0":
            case "off":
            case "disabled":
                return Boolean.FALSE;
            default:
                return null;
        }
    }

    /** Entier du début de la chaîne ({@code "3719520"}, {@code "42 Celsius"}), ou {@code null}. */
    static Integer integer(String v) {
        if (v == null) {
            return null;
        }
        String t = v.trim();
        int end = 0;
        if (end < t.length() && (t.charAt(end) == '-' || t.charAt(end) == '+')) {
            end++;
        }
        int digits = end;
        while (end < t.length() && Character.isDigit(t.charAt(end))) {
            end++;
        }
        if (end == digits) {
            return null;
        }
        try {
            return Integer.valueOf(t.substring(0, end));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
