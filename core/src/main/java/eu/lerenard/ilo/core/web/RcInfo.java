package eu.lerenard.ilo.core.web;

/** Réponse de {@code GET /json/rc_info} (iLO 3) : paramètres de la console distante. */
public final class RcInfo {
    public final String encKey;
    public final int encType;
    public final int rcPort;
    public final String vmKey;
    public final int vmPort;
    public final String protocolVersion;
    public final String optionalFeatures;
    public final String serverName;
    /** JSON brut (contient des clés : ne jamais le journaliser). */
    public final String raw;

    private RcInfo(String raw) {
        this.raw = raw;
        this.encKey = Json.string(raw, "enc_key");
        this.encType = Json.integer(raw, "enc_type", 0);
        this.rcPort = Json.integer(raw, "rc_port", 17990);
        this.vmKey = Json.string(raw, "vm_key");
        this.vmPort = Json.integer(raw, "vm_port", 17988);
        this.protocolVersion = Json.string(raw, "protocol_version");
        String f = Json.string(raw, "optional_features");
        this.optionalFeatures = f == null ? "" : f;
        this.serverName = Json.string(raw, "server_name");
    }

    public static RcInfo parse(String json) {
        return new RcInfo(json);
    }

    /** Vrai si la fonctionnalité optionnelle (par ex. {@code ENCRYPT_KEY}) est annoncée. */
    public boolean hasFeature(String name) {
        for (String f : optionalFeatures.split(";")) {
            if (f.trim().equals(name)) {
                return true;
            }
        }
        return false;
    }
}
