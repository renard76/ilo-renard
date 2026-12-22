package eu.lerenard.ilo.core.vmedia;

import eu.lerenard.ilo.core.i18n.Messages;
/**
 * Blocs RIBCL du média virtuel par URL (iLO 2 et iLO 3), d'après les guides « Scripting and Command Line » :
 * {@code INSERT_VIRTUAL_MEDIA DEVICE= IMAGE_URL=}, {@code EJECT_VIRTUAL_MEDIA DEVICE=} et
 * {@code SET_VM_STATUS DEVICE=} avec {@code VM_BOOT_OPTION}/{@code VM_WRITE_PROTECT}. Les blocs sont à passer à
 * {@code IloSession.ribcl}. Ce sont des commandes d'écriture : elles ne sont JAMAIS exécutées par les tests en
 * direct et l'application doit les faire confirmer.
 */
public final class VmediaCommands {
    private VmediaCommands() {
    }

    /** Options de démarrage de {@code VM_BOOT_OPTION}. */
    public enum BootOption {
        BOOT_ALWAYS,
        BOOT_ONCE,
        NO_BOOT,
        CONNECT,
        DISCONNECT
    }

    /** Notifie l'iLO de l'emplacement d'une image ({@code http} ou {@code https}) ; ne la connecte pas. */
    public static String insert(String device, String imageUrl) {
        checkDevice(device);
        if (imageUrl == null || imageUrl.trim().isEmpty()) {
            throw new IllegalArgumentException("URL d'image vide");
        }
        String u = imageUrl.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            throw new IllegalArgumentException("L'URL doit commencer par http:// ou https://");
        }
        return "<RIB_INFO MODE=\"write\"><INSERT_VIRTUAL_MEDIA DEVICE=\"" + device + "\" IMAGE_URL=\"" + escape(u)
                + "\"/></RIB_INFO>";
    }

    /** Éjecte l'image du périphérique. */
    public static String eject(String device) {
        checkDevice(device);
        return "<RIB_INFO MODE=\"write\"><EJECT_VIRTUAL_MEDIA DEVICE=\"" + device + "\"/></RIB_INFO>";
    }

    /**
     * Règle l'état du périphérique ; {@code writeProtect} (Y/N) n'a pas de sens pour le CD-ROM et peut être
     * {@code null} ainsi que {@code boot}.
     */
    public static String setStatus(String device, BootOption boot, Boolean writeProtect) {
        checkDevice(device);
        StringBuilder b = new StringBuilder("<RIB_INFO MODE=\"write\"><SET_VM_STATUS DEVICE=\"").append(device).append("\">");
        if (boot != null) {
            b.append("<VM_BOOT_OPTION VALUE=\"").append(boot.name()).append("\"/>");
        }
        if (writeProtect != null) {
            b.append("<VM_WRITE_PROTECT VALUE=\"").append(writeProtect ? "Y" : "N").append("\"/>");
        }
        return b.append("</SET_VM_STATUS></RIB_INFO>").toString();
    }

    /** Lecture de l'état (seule commande exécutable en lecture seule). */
    public static String status(String device) {
        checkDevice(device);
        return "<RIB_INFO MODE=\"read\"><GET_VM_STATUS DEVICE=\"" + device + "\"/></RIB_INFO>";
    }

    private static void checkDevice(String device) {
        if (!"FLOPPY".equals(device) && !"CDROM".equals(device)) {
            throw new IllegalArgumentException(Messages.t("media.device"));
        }
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
