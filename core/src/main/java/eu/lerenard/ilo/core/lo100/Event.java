package eu.lerenard.ilo.core.lo100;

import java.time.LocalDateTime;

/** Entrée du journal d'événements système (SEL) du LO100. */
public final class Event {
    private final int id;
    private final LocalDateTime timestamp;
    private final String description;

    public Event(int id, LocalDateTime timestamp, String description) {
        this.id = id;
        this.timestamp = timestamp;
        this.description = description;
    }

    /** Identifiant d'enregistrement du SEL (1 à 65534). */
    public int id() {
        return id;
    }

    /**
     * Horloge du BMC au moment de l'événement, <b>sans fuseau</b> : le SEL ne le fournit pas et il n'est pas
     * deviné. Null si l'horloge du BMC n'était pas réglée (événement antérieur à l'initialisation) ou si
     * l'enregistrement n'en porte pas.
     */
    public LocalDateTime timestamp() {
        return timestamp;
    }

    /** Description (vocabulaire IPMI), éventuellement précédée du type et du numéro de capteur. */
    public String description() {
        return description;
    }

    @Override
    public String toString() {
        return id + (timestamp == null ? "" : " " + timestamp) + " " + description;
    }
}
