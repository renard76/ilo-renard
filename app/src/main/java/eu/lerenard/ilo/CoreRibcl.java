package eu.lerenard.ilo;

import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.io.IOException;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Lectures RIBCL simples (lecture seule) utilisées par la liste et la console. */
final class CoreRibcl {
    private CoreRibcl() {
    }

    /** État d'alimentation de l'hôte : {@code ON} ou {@code OFF}. */
    static String hostPower(IloSession s) throws IOException {
        RibclResult r = s.ribcl("<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>");
        requireOk(r);
        Element e = withAttribute(r, "HOST_POWER");
        return e == null ? null : e.getAttribute("HOST_POWER");
    }

    /** Version du firmware iLO et type de processeur de gestion ({@code {version, processeur}}). */
    static String[] firmware(IloSession s) throws IOException {
        RibclResult r = s.ribcl("<RIB_INFO MODE=\"read\"><GET_FW_VERSION/></RIB_INFO>");
        requireOk(r);
        Element e = withAttribute(r, "FIRMWARE_VERSION");
        if (e == null) {
            return new String[] {null, null};
        }
        return new String[] {e.getAttribute("FIRMWARE_VERSION"),
                e.hasAttribute("MANAGEMENT_PROCESSOR") ? e.getAttribute("MANAGEMENT_PROCESSOR") : null};
    }

    private static void requireOk(RibclResult r) throws IOException {
        RibclResult.Status err = r.error();
        if (err != null) {
            throw new IloException("RIBCL " + err.code + " : " + err.message);
        }
    }

    private static Element withAttribute(RibclResult r, String attr) {
        NodeList all = r.data().getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Element e = (Element) all.item(i);
            if (e.hasAttribute(attr)) {
                return e;
            }
        }
        return null;
    }
}
