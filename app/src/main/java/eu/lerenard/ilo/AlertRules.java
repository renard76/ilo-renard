package eu.lerenard.ilo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Règles déterministes de transition pour les alertes de surveillance. */
public final class AlertRules {
    private AlertRules() {}

    public enum Type { POWER_CHANGED, HEALTH_CRITICAL, HEALTH_DEGRADED, HEALTH_RECOVERED,
        TEMPERATURE_HIGH, TEMPERATURE_RECOVERED, UNREACHABLE, RECONNECTED }

    public static final class Alert {
        public final Type type;
        public final String previousPower;
        public final String currentPower;
        public final double temperature;
        private Alert(Type type, String previousPower, String currentPower, double temperature) {
            this.type = type; this.previousPower = previousPower; this.currentPower = currentPower; this.temperature = temperature;
        }
        private static Alert simple(Type type) { return new Alert(type, null, null, Double.NaN); }
    }

    public static final class State {
        public final String power;
        public final int health;
        public final double temperature;
        public final int failures;
        public final boolean reachable;
        public State(String power, int health, double temperature, int failures, boolean reachable) {
            this.power = power == null ? "INCONNU" : power;
            this.health = health;
            this.temperature = temperature;
            this.failures = Math.max(0, failures);
            this.reachable = reachable;
        }
    }

    public static final class Result {
        public final State state;
        public final List<Alert> alerts;
        Result(State state, List<Alert> alerts) {
            this.state = state;
            this.alerts = Collections.unmodifiableList(alerts);
        }
    }

    /** Déclenche sur une transition, conserve les alertes tant que l'état persiste, annonce le rétablissement. */
    public static Result evaluate(State previous, State current, double temperatureLimit) {
        Objects.requireNonNull(current, "current");
        List<Alert> alerts = new ArrayList<>();
        if (!current.reachable) {
            int failures = previous == null ? 1 : previous.failures + 1;
            State next = new State(previous == null ? "INCONNU" : previous.power,
                    previous == null ? 0 : previous.health, previous == null ? Double.NaN : previous.temperature,
                    failures, false);
            if (failures == 3) alerts.add(Alert.simple(Type.UNREACHABLE));
            return new Result(next, alerts);
        }
        if (previous != null && !previous.reachable) alerts.add(Alert.simple(Type.RECONNECTED));
        if (previous != null && previous.reachable && !Objects.equals(previous.power, current.power))
            alerts.add(new Alert(Type.POWER_CHANGED, previous.power, current.power, Double.NaN));
        if (current.health >= 2 && (previous == null || previous.health < 2)) alerts.add(Alert.simple(Type.HEALTH_CRITICAL));
        else if (current.health == 1 && (previous == null || previous.health != 1)) alerts.add(Alert.simple(Type.HEALTH_DEGRADED));
        else if (previous != null && previous.health > 0 && current.health == 0) alerts.add(Alert.simple(Type.HEALTH_RECOVERED));
        boolean hot = current.temperature > temperatureLimit;
        boolean wasHot = previous != null && previous.temperature > temperatureLimit;
        if (hot && !wasHot) alerts.add(new Alert(Type.TEMPERATURE_HIGH, null, null, current.temperature));
        else if (!hot && wasHot) alerts.add(Alert.simple(Type.TEMPERATURE_RECOVERED));
        return new Result(new State(current.power, current.health, current.temperature, 0, true), alerts);
    }
}
