package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import org.w3c.dom.Element;

/**
 * Consommation électrique en watts. Deux sources : {@code GET_POWER_READINGS} (iLO 2 : moyenne, minimum et
 * maximum exigent la licence Advanced) et le bloc {@code POWER_SUPPLY_SUMMARY} de la santé (iLO 3). Une
 * mesure instantanée à 0 W sur un serveur allumé signifie « pas de mesure » et non « 0 W ».
 */
public final class PowerReadings {
    private final Integer present;
    private final Integer average;
    private final Integer maximum;
    private final Integer minimum;

    private PowerReadings(Integer present, Integer average, Integer maximum, Integer minimum) {
        this.present = present;
        this.average = average;
        this.maximum = maximum;
        this.minimum = minimum;
    }

    public Integer presentWatts() {
        return present;
    }

    /** {@code null} sans licence Advanced. */
    public Integer averageWatts() {
        return average;
    }

    public Integer maximumWatts() {
        return maximum;
    }

    public Integer minimumWatts() {
        return minimum;
    }

    /** Vrai si la mesure instantanée est renseignée et non nulle. */
    public boolean hasPresent() {
        return present != null && present > 0;
    }

    /**
     * Valeur à mettre en avant pour un serveur allumé : la mesure instantanée si elle existe, sinon la
     * moyenne (l'iLO 2 renvoie 0 W en instantané mais une moyenne), sinon {@code null} (aucun capteur).
     */
    public Integer headlineWatts() {
        if (hasPresent()) {
            return present;
        }
        return average != null && average > 0 ? average : null;
    }

    /** Vrai si {@link #headlineWatts()} est la moyenne faute de mesure instantanée. */
    public boolean headlineIsAverage() {
        return !hasPresent() && headlineWatts() != null;
    }

    public static PowerReadings parse(RibclResult r) throws CommandFailedException {
        return fromReadingsElement(Xml.require(r, "GET_POWER_READINGS"));
    }

    /** Parses a power readings element already selected from a validated partial batch. */
    public static PowerReadings fromReadingsElement(Element root) {
        return new PowerReadings(
                Xml.integer(Xml.value(root, "PRESENT_POWER_READING")),
                Xml.integer(Xml.value(root, "AVERAGE_POWER_READING")),
                Xml.integer(Xml.value(root, "MAXIMUM_POWER_READING")),
                Xml.integer(Xml.value(root, "MINIMUM_POWER_READING")));
    }

    /** Lecture du résumé d'alimentation de la santé (iLO 3, valeur du type {@code "0 Watts"}), ou {@code null}. */
    public static PowerReadings fromHealth(HealthReport health) {
        return fromSummaryValue(health == null ? null : health.powerSummary().get("PRESENT_POWER_READING"));
    }

    /** Parses a health summary selected from a validated partial batch. */
    public static PowerReadings fromHealthSummary(Element summary) {
        return fromSummaryValue(summary == null ? null : Xml.value(summary, "PRESENT_POWER_READING"));
    }

    private static PowerReadings fromSummaryValue(String value) {
        Integer watts = Xml.integer(value);
        return watts == null ? null : new PowerReadings(watts, null, null, null);
    }

    /** Plafond de puissance ({@code GET_POWER_CAP}) tel que reçu, sans guillemets ({@code OFF}, {@code 350}…). */
    public static String parsePowerCap(RibclResult r) throws CommandFailedException {
        return fromPowerCapElement(Xml.require(r, "GET_POWER_CAP"));
    }

    /** Parses a power cap element already selected from a validated partial batch. */
    public static String fromPowerCapElement(Element root) {
        String v = Xml.text(root, "POWER_CAP");
        return v == null ? "" : v;
    }
}
