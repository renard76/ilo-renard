package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.Locale;
import org.w3c.dom.Element;

/** État d'un lecteur de média virtuel ({@code GET_VM_STATUS}). */
public final class VmStatus {
    private final String applet;
    private final String device;
    private final String bootOption;
    private final String writeProtect;
    private final String imageInserted;
    private final String imageUrl;

    private VmStatus(String applet, String device, String bootOption, String writeProtect, String imageInserted,
            String imageUrl) {
        this.applet = applet;
        this.device = device;
        this.bootOption = bootOption;
        this.writeProtect = writeProtect;
        this.imageInserted = imageInserted;
        this.imageUrl = imageUrl;
    }

    /** {@code CONNECTED} ou {@code DISCONNECTED} : un client (applet, console native) est branché. */
    public String applet() {
        return applet;
    }

    public boolean appletConnected() {
        return applet.equalsIgnoreCase("CONNECTED");
    }

    /** {@code FLOPPY} ou {@code CDROM}. */
    public String device() {
        return device;
    }

    /** {@code BOOT_ALWAYS}, {@code BOOT_ONCE} ou {@code NO_BOOT}. */
    public String bootOption() {
        return bootOption;
    }

    public boolean writeProtected() {
        return isYes(writeProtect);
    }

    /** Une image est montée par URL ({@code INSERT_VIRTUAL_MEDIA}). */
    public boolean imageInserted() {
        return isYes(imageInserted);
    }

    /** URL de l'image montée, chaîne vide si aucune. */
    public String imageUrl() {
        return imageUrl;
    }

    private static boolean isYes(String v) {
        String s = v.trim().toLowerCase(Locale.ROOT);
        return s.equals("yes") || s.equals("y") || s.equals("true");
    }

    public static VmStatus parse(RibclResult r) throws CommandFailedException {
        Element e = Xml.require(r, "GET_VM_STATUS");
        return new VmStatus(
                Xml.attr(e, "VM_APPLET").trim(),
                Xml.attr(e, "DEVICE").trim(),
                Xml.attr(e, "BOOT_OPTION").trim(),
                Xml.attr(e, "WRITE_PROTECT").trim(),
                Xml.attr(e, "IMAGE_INSERTED").trim(),
                Xml.attr(e, "IMAGE_URL").trim());
    }
}
