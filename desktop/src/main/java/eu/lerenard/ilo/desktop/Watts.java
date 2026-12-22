package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.model.PowerReadings;

/** Choix de la valeur de consommation à afficher parmi les sources de l'iLO. */
final class Watts {
    final Integer value;
    /** La valeur est la moyenne, faute de mesure instantanée. */
    final boolean average;

    private Watts(Integer value, boolean average) {
        this.value = value;
        this.average = average;
    }

    /**
     * Mesure instantanée de {@code GET_POWER_READINGS} (iLO 2), sinon résumé d'alimentation de la santé (iLO 3), sinon
     * moyenne, sinon 0 W pour un serveur éteint, sinon rien. Un 0 W instantané sur un serveur allumé signifie « pas de
     * mesure », pas « 0 W ».
     */
    static Watts pick(PowerReadings direct, PowerReadings health, boolean off) {
        if (direct != null && direct.hasPresent()) {
            return new Watts(direct.presentWatts(), false);
        }
        if (health != null && health.hasPresent()) {
            return new Watts(health.presentWatts(), false);
        }
        if (direct != null && direct.averageWatts() != null && direct.averageWatts() > 0) {
            return new Watts(direct.averageWatts(), true);
        }
        return new Watts(off ? Integer.valueOf(0) : null, false);
    }
}
