package eu.lerenard.ilo.core.lo100;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Lecture d'un capteur IPMI du LO100 (SDR), valeur immuable. */
public final class SensorReading {
    /** État du capteur : seuils franchis pour un capteur analogique, {@code OK} pour un capteur discret. */
    public enum Status {
        OK,
        NON_CRITICAL,
        CRITICAL,
        NON_RECOVERABLE,
        UNAVAILABLE
    }

    private final String name;
    private final String type;
    private final Double value;
    private final String unit;
    private final boolean percentage;
    private final Status status;
    private final List<String> states;
    private final String problem;

    public SensorReading(String name, String type, Double value, String unit, boolean percentage, Status status,
            List<String> states, String problem) {
        this.name = name;
        this.type = type;
        this.value = value;
        this.unit = unit;
        this.percentage = percentage;
        this.status = status;
        this.states = states == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(states));
        this.problem = problem;
    }

    /** Nom du capteur, par ex. « Temp 1 ». */
    public String name() {
        return name;
    }

    /** Type IPMI du capteur (noms de la spécification : {@code Temperature}, {@code Fan}, {@code Voltage}...). */
    public String type() {
        return type;
    }

    /** Valeur analogique convertie, ou null pour un capteur discret ou illisible. */
    public Double value() {
        return value;
    }

    /** Symbole de l'unité (« °C », « RPM », « V »...), chaîne vide si non précisée. */
    public String unit() {
        return unit;
    }

    /** Vrai si la valeur est un pourcentage de l'unité. */
    public boolean percentage() {
        return percentage;
    }

    public Status status() {
        return status;
    }

    /** États discrets ou seuils actifs, dans le vocabulaire IPMI (anglais) ; vide si aucun. */
    public List<String> states() {
        return states;
    }

    /** Raison pour laquelle la lecture est inutilisable (capteur non balayé...), ou null. */
    public String problem() {
        return problem;
    }

    @Override
    public String toString() {
        return name + " (" + type + ") = " + (value == null ? "-" : value + " " + unit) + " " + status;
    }
}
