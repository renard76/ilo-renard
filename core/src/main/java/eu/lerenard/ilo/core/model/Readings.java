package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import org.w3c.dom.Element;

/**
 * Lectures simples à valeur unique du bloc {@code SERVER_INFO}. Chaque méthode échoue par
 * {@link CommandFailedException} (voir {@link CommandFailedException#isUnsupported()}).
 */
public final class Readings {
    private Readings() {
    }

    /** {@code GET_SERVER_NAME}. */
    public static String serverName(RibclResult r) throws CommandFailedException {
        return Xml.attr(Xml.require(r, "SERVER_NAME"), "VALUE").trim();
    }

    /** {@code GET_UID_STATUS} : vrai si le voyant UID est allumé ({@code ON}). */
    public static boolean uidOn(RibclResult r) throws CommandFailedException {
        return Xml.attr(Xml.require(r, "GET_UID_STATUS"), "UID").trim().equalsIgnoreCase("ON");
    }

    /** {@code GET_SERVER_POWER_ON_TIME} : minutes sous tension cumulées, ou {@code null}. */
    public static Long powerOnMinutes(RibclResult r) throws CommandFailedException {
        String v = Xml.attr(Xml.require(r, "SERVER_POWER_ON_MINUTES"), "VALUE").trim();
        try {
            return Long.valueOf(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * {@code GET_SERVER_AUTO_PWR} : mode de démarrage automatique ({@code No}, {@code Yes},
     * {@code ON}, {@code RESTORE}, {@code Random}, {@code 15}…), tel que reçu.
     */
    public static String autoPowerMode(RibclResult r) throws CommandFailedException {
        Element root = Xml.require(r, "GET_SERVER_AUTO_PWR");
        return Xml.value(root, "SERVER_AUTO_PWR", "");
    }

    /** {@code GET_HOST_POWER_SAVER_STATUS} : {@code OFF}, {@code MIN}, {@code AUTO}, {@code MAX}. */
    public static String powerSaverMode(RibclResult r) throws CommandFailedException {
        return Xml.attr(Xml.require(r, "GET_HOST_POWER_SAVER"), "HOST_POWER_SAVER").trim();
    }

    /** {@code GET_PRODUCT_NAME} (iLO 3, bloc {@code SERVER_INFO}) : {@code ProLiant ML110 G7}. */
    public static String productName(RibclResult r) throws CommandFailedException {
        return Xml.value(Xml.require(r, "GET_PRODUCT_NAME"), "PRODUCT_NAME", "");
    }

    /** {@code GET_POWER_CAP} (iLO 2) : {@code OFF} ou la limite en watts, tel que reçu. */
    public static String powerCap(RibclResult r) throws CommandFailedException {
        String t = Xml.text(Xml.require(r, "GET_POWER_CAP"), "POWER_CAP");
        return t == null ? "" : t;
    }

    /** {@code GET_HOST_PWR_MICRO_VER} : version du microcontrôleur d'alimentation. */
    public static String powerMicroVersion(RibclResult r) throws CommandFailedException {
        Element e = Xml.child(Xml.require(r, "GET_HOST_PWR_MICRO_VER"), "PWR_MICRO");
        return e == null ? "" : Xml.attr(e, "VERSION").trim();
    }
}
