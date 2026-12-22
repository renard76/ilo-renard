package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.Locale;
import org.w3c.dom.Element;

/** Firmware et licence de l'iLO ({@code GET_FW_VERSION}). */
public final class FirmwareInfo {
    private final String version;
    private final String date;
    private final String managementProcessor;
    private final String licenseType;

    private FirmwareInfo(String version, String date, String managementProcessor, String licenseType) {
        this.version = version;
        this.date = date;
        this.managementProcessor = managementProcessor;
        this.licenseType = licenseType;
    }

    /** Version du firmware ({@code 2.33}, {@code 1.94}). */
    public String version() {
        return version;
    }

    /** Date de compilation ({@code Mar 20 2018}). */
    public String date() {
        return date;
    }

    /** {@code iLO2}, {@code iLO3}, … */
    public String managementProcessor() {
        return managementProcessor;
    }

    /** Type de licence ({@code iLO 2 Advanced}) ; chaîne vide si absent. */
    public String licenseType() {
        return licenseType;
    }

    /** Génération déduite du processeur de gestion, ou {@code null} si ni iLO 2 ni iLO 3. */
    public Generation generation() {
        switch (managementProcessor.toLowerCase(Locale.ROOT).replace(" ", "")) {
            case "ilo2":
                return Generation.ILO2;
            case "ilo3":
                return Generation.ILO3;
            default:
                return null;
        }
    }

    public static FirmwareInfo parse(RibclResult r) throws CommandFailedException {
        Element e = Xml.require(r, "GET_FW_VERSION");
        return new FirmwareInfo(
                Xml.attr(e, "FIRMWARE_VERSION").trim(),
                Xml.attr(e, "FIRMWARE_DATE").trim(),
                Xml.attr(e, "MANAGEMENT_PROCESSOR").trim(),
                Xml.attr(e, "LICENSE_TYPE").trim());
    }
}
