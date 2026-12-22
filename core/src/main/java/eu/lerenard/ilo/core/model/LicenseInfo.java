package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.w3c.dom.Element;

/**
 * Licence de l'iLO. La clé est un secret : {@link #toString()} ne l'affiche jamais et
 * {@link #maskedKey()} n'en révèle que la fin.
 */
public final class LicenseInfo {
    private final String type;
    private final String key;
    private final String installDate;
    private final String licenseClass;

    private LicenseInfo(String type, String key, String installDate, String licenseClass) {
        this.type = type;
        this.key = key;
        this.installDate = installDate;
        this.licenseClass = licenseClass;
    }

    /** {@code iLO 3 Advanced}. */
    public String type() {
        return type;
    }

    /** Clé complète, chaîne vide si l'iLO ne la renvoie pas (iLO 2). */
    public String key() {
        return key;
    }

    /** Clé masquée : {@code *****-*****-*****-*****-2SS4W} (les 5 derniers caractères). */
    public String maskedKey() {
        if (key.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder(key.length());
        int visibleFrom = Math.max(0, key.length() - 5);
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            b.append(c == '-' || i >= visibleFrom ? c : '*');
        }
        return b.toString();
    }

    public String installDate() {
        return installDate;
    }

    /** Classe de licence ({@code FQL}, …). */
    public String licenseClass() {
        return licenseClass;
    }

    /** {@code GET_ALL_LICENSES} (iLO 3) : toutes les licences installées. */
    public static List<LicenseInfo> parseAll(RibclResult r) throws CommandFailedException {
        Element root = Xml.require(r, "GET_ALL_LICENSES");
        List<LicenseInfo> out = new ArrayList<>();
        for (Element l : Xml.children(root, "LICENSE")) {
            out.add(new LicenseInfo(
                    Xml.value(l, "LICENSE_TYPE", ""),
                    Xml.value(l, "LICENSE_KEY", ""),
                    Xml.value(l, "LICENSE_INSTALL_DATE", ""),
                    Xml.value(l, "LICENSE_CLASS", "")));
        }
        return Collections.unmodifiableList(out);
    }

    /** Licence de l'iLO 2, qui ne connaît que le type ({@code GET_FW_VERSION}). */
    public static LicenseInfo fromFirmware(FirmwareInfo fw) {
        return new LicenseInfo(fw.licenseType(), "", "", "");
    }

    @Override
    public String toString() {
        return "LicenseInfo[" + type + "]";
    }
}
