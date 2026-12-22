package eu.lerenard.ilo.core;

import eu.lerenard.ilo.core.ribcl.HttpWire;
import eu.lerenard.ilo.core.tls.CertificatePin;
import eu.lerenard.ilo.core.tls.LegacyTls;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Détection de la génération d'un iLO par {@code /xmldata?item=all} (sans authentification) :
 * HTTP clair sur le port 80, ou à défaut HTTPS avec le TLS hérité de chaque génération iLO. Un
 * LO100 ({@code Lights-Out 100}) est reconnu par la même page, servie en clair ; ni TLS ni RIBCL ne
 * lui sont proposés.
 */
public final class Detect {
    private static final String PATH = "/xmldata?item=all";
    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int READ_TIMEOUT_MS = 10000;
    private static final Pattern GENERATION = Pattern.compile("(?i)(?:iLO|Lights-Out)\\s*(\\d+)");
    private static final Pattern LO100 = Pattern.compile("(?i)Lights-Out\\s*100\\b");

    private Detect() {
    }

    public static final class Result {
        public final Generation generation;
        /** Modèle du serveur ({@code <SPN>}), par ex. « ProLiant ML350 G6 ». */
        public final String model;
        /** Version du firmware iLO ({@code <FWRI>}), par ex. « 2.33 ». */
        public final String firmware;
        /** Nom du processeur de gestion ({@code <PN>}). */
        public final String productName;

        Result(Generation generation, String model, String firmware, String productName) {
            this.generation = generation;
            this.model = model;
            this.firmware = firmware;
            this.productName = productName;
        }
    }

    public static Result probe(String host) throws IOException {
        String xml;
        try {
            xml = fetchPlain(host);
        } catch (IOException plainFailure) {
            xml = fetchTls(host, plainFailure);
        }
        return parse(xml);
    }

    private static String fetchPlain(String host) throws IOException {
        HttpWire.Opener opener = () -> {
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress(host, 80), CONNECT_TIMEOUT_MS);
                s.setSoTimeout(READ_TIMEOUT_MS);
            } catch (IOException e) {
                s.close();
                throw e;
            }
            return s;
        };
        return body(HttpWire.get(opener, host, PATH, null));
    }

    private static String fetchTls(String host, IOException plainFailure) throws IOException {
        IOException last = plainFailure;
        for (Generation g : Generation.ilos()) {
            final Generation gen = g;
            HttpWire.Opener opener =
                    () -> LegacyTls.open(host, 443, gen, READ_TIMEOUT_MS, CertificatePin.trustOnce());
            try {
                return body(HttpWire.get(opener, host, PATH, null));
            } catch (IOException e) {
                last = e;
            }
        }
        throw new IloException("iLO injoignable sur " + host + " (ports 80 et 443) : " + last.getMessage(), last);
    }

    private static String body(HttpWire.Response r) throws IOException {
        if (r.status != 200) {
            throw new IloException("HTTP " + r.status + " sur " + PATH);
        }
        return r.text();
    }

    static Result parse(String xml) throws IOException {
        Document doc;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            try {
                f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (ParserConfigurationException unsupported) {
                // analyseur sans ce réglage (Android) : il n'ouvre pas d'entités externes par défaut
            }
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(new org.xml.sax.helpers.DefaultHandler());
            doc = b.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        } catch (ParserConfigurationException | SAXException e) {
            throw new IloException(eu.lerenard.ilo.core.i18n.Messages.t("core.detect.unreadable", e.getMessage()), e);
        }
        String pn = text(doc, "PN");
        if (pn == null) {
            throw new IloException(eu.lerenard.ilo.core.i18n.Messages.t("core.detect.no_pn"));
        }
        Matcher m = GENERATION.matcher(pn);
        if (!m.find()) {
            throw new IloException("iLO non reconnue : " + pn);
        }
        int n = Integer.parseInt(m.group(1));
        Generation g;
        if (LO100.matcher(pn).find()) {
            // Lights-Out 100 : IPMI seulement, aucune tentative TLS ni RIBCL.
            g = Generation.LO100;
        } else if (n == 2) {
            g = Generation.ILO2;
        } else if (n == 3) {
            g = Generation.ILO3;
        } else if (n >= 4) {
            throw new IloException(eu.lerenard.ilo.core.i18n.Messages.t("core.detect.unsupported"));
        } else {
            throw new IloException("iLO non reconnue : " + pn);
        }
        return new Result(g, text(doc, "SPN"), text(doc, "FWRI"), pn);
    }

    private static String text(Document doc, String tag) {
        NodeList l = doc.getElementsByTagName(tag);
        if (l.getLength() == 0) {
            return null;
        }
        String s = l.item(0).getTextContent();
        return s == null ? null : s.trim();
    }
}
