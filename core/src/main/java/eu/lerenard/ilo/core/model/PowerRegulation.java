package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import org.w3c.dom.Element;

/** Régulateur de puissance et alerte de puissance ({@code GET_PWREG}). */
public final class PowerRegulation {
    private final String capMode;
    private final String efficiencyMode;
    private final String alertType;
    private final Integer alertThreshold;
    private final Integer alertDuration;

    private PowerRegulation(String capMode, String efficiencyMode, String alertType, Integer alertThreshold,
            Integer alertDuration) {
        this.capMode = capMode;
        this.efficiencyMode = efficiencyMode;
        this.alertType = alertType;
        this.alertThreshold = alertThreshold;
        this.alertDuration = alertDuration;
    }

    /** Mode de plafonnement ({@code OFF} ou {@code MAN}), chaîne vide si absent. */
    public String capMode() {
        return capMode;
    }

    /** Mode d'efficacité 1..4 tel que reçu (sans guillemets), chaîne vide si absent. */
    public String efficiencyMode() {
        return efficiencyMode;
    }

    /** {@code DISABLED}, {@code PEAK} ou {@code AVERAGE}. */
    public String alertType() {
        return alertType;
    }

    /** Seuil d'alerte en watts. */
    public Integer alertThreshold() {
        return alertThreshold;
    }

    /** Durée d'échantillonnage en minutes. */
    public Integer alertDuration() {
        return alertDuration;
    }

    public static PowerRegulation parse(RibclResult r) throws CommandFailedException {
        Element root = Xml.require(r, "GET_PWREG");
        Element pcap = Xml.child(root, "PCAP");
        Element alert = Xml.child(root, "PWRALERT");
        String eff = Xml.text(root, "EFFICIENCY_MODE");
        return new PowerRegulation(
                pcap == null ? "" : Xml.attr(pcap, "MODE").trim(),
                eff == null ? "" : eff,
                alert == null ? "" : Xml.attr(alert, "TYPE").trim(),
                alert == null ? null : Xml.integer(Xml.attr(alert, "THRESHOLD")),
                alert == null ? null : Xml.integer(Xml.attr(alert, "DURATION")));
    }
}
