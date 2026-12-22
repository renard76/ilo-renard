package eu.lerenard.ilo.core.ribcl;

import eu.lerenard.ilo.core.i18n.Messages;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Réponse RIBCL analysée. Une réponse brute est une suite de documents {@code <RIBCL>}
 * concaténés, chacun précédé éventuellement d'une déclaration XML.
 */
public final class RibclResult {

    public static final class Status {
        public final String code;
        public final String message;

        public Status(String code, String message) {
            this.code = code;
            this.message = message;
        }

        public boolean isZero() {
            return code == null || code.equalsIgnoreCase("0x0000");
        }
    }

    private static final Pattern XML_DECL = Pattern.compile("<\\?xml[^>]*\\?>");

    /** Valeur de {@code MESSAGE} entre apostrophes ou guillemets ; l'iLO n'y échappe ni {@code <} ni {@code &}. */
    private static final Pattern MESSAGE_ATTR =
            Pattern.compile("(MESSAGE\\s*=\\s*)(?:'([^']*)'|\"([^\"]*)\")", Pattern.DOTALL);

    /**
     * Les messages d'erreur de l'iLO reprennent la ligne fautive telle quelle
     * ({@code near "<" in the line: ...}), ce qui rend le document mal formé.
     */
    static String escapeMessageAttributes(String raw) {
        java.util.regex.Matcher m = MESSAGE_ATTR.matcher(raw);
        StringBuilder out = new StringBuilder(raw.length() + 16);
        while (m.find()) {
            boolean single = m.group(2) != null;
            String value = single ? m.group(2) : m.group(3);
            String escaped = value.replaceAll("&(?!(?:amp|lt|gt|quot|apos|#\\d+|#x[0-9a-fA-F]+);)", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;");
            char q = single ? '\'' : '"';
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(m.group(1) + q + escaped + q));
        }
        m.appendTail(out);
        return out.toString();
    }

    private final List<Status> statuses;
    private final Element data;

    private RibclResult(List<Status> statuses, Element data) {
        this.statuses = Collections.unmodifiableList(statuses);
        this.data = data;
    }

    /** Statuts de tous les éléments {@code RESPONSE}, dans l'ordre. */
    public List<Status> statuses() {
        return statuses;
    }

    /** Vrai si aucun statut n'est différent de {@code 0x0000}. */
    public boolean ok() {
        return error() == null;
    }

    /** Premier statut non nul, ou null. */
    public Status error() {
        for (Status s : statuses) {
            if (!s.isZero()) {
                return s;
            }
        }
        return null;
    }

    /** Racine factice {@code <DATA>} contenant les nœuds de données (hors RIBCL et RESPONSE). */
    public Element data() {
        return data;
    }

    /** Premier descendant portant ce nom de balise, ou null. */
    public Element first(String tag) {
        NodeList l = data.getElementsByTagName(tag);
        return l.getLength() == 0 ? null : (Element) l.item(0);
    }

    public static RibclResult parse(String raw) throws IOException {
        String cleaned = escapeMessageAttributes(XML_DECL.matcher(raw).replaceAll(""));
        String wrapped = "<ROOT>" + cleaned + "</ROOT>";
        Document doc;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            try {
                f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (ParserConfigurationException unsupported) {
                // analyseur sans ce réglage (Android) : il n'ouvre pas d'entités externes par défaut
            }
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(new org.xml.sax.helpers.DefaultHandler());
            doc = b.parse(new ByteArrayInputStream(wrapped.getBytes(StandardCharsets.UTF_8)));
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException(Messages.t("core.ribcl.unreadable", e.getMessage()), e);
        }
        List<Status> statuses = new ArrayList<>();
        Document out;
        try {
            out = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        } catch (ParserConfigurationException e) {
            throw new IOException(e);
        }
        Element dataRoot = out.createElement("DATA");
        out.appendChild(dataRoot);
        for (Node n = doc.getDocumentElement().getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element ribcl = (Element) n;
            if (!"RIBCL".equals(ribcl.getTagName())) {
                continue;
            }
            for (Node c = ribcl.getFirstChild(); c != null; c = c.getNextSibling()) {
                if (c.getNodeType() != Node.ELEMENT_NODE) {
                    continue;
                }
                Element ce = (Element) c;
                if ("RESPONSE".equals(ce.getTagName())) {
                    statuses.add(new Status(ce.getAttribute("STATUS"), ce.getAttribute("MESSAGE")));
                } else {
                    dataRoot.appendChild(out.importNode(ce, true));
                }
            }
        }
        return new RibclResult(statuses, dataRoot);
    }
}
