package eu.lerenard.ilo.desktop;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Détecte les transitions de surveillance sans dépendance à l'interface. */
public final class AlertRules {
    public static final class Observation {
        public final String power;
        public final String health;
        public final Double temperatureC;
        public final boolean reachable;

        public Observation(String power, String health, Double temperatureC, boolean reachable) {
            this.power = power;
            this.health = health;
            this.temperatureC = temperatureC;
            this.reachable = reachable;
        }
    }

    public static final class Event {
        public final Instant time;
        public final String serverId;
        public final String message;
        public Event(Instant time, String serverId, String message) {
            this.time = time;
            this.serverId = serverId;
            this.message = message;
        }
    }

    private static final class State {
        String power;
        boolean degraded;
        boolean hot;
        boolean unreachable;
        int failures;
    }

    private final Map<String, State> states = new HashMap<>();
    private final int unreachableCount;

    public AlertRules() { this(3); }
    public AlertRules(int unreachableCount) {
        if (unreachableCount < 1) throw new IllegalArgumentException(I18n.t("fleet.exception.interval"));
        this.unreachableCount = unreachableCount;
    }

    public synchronized List<Event> observe(String serverId, Observation observation, double thresholdC, Instant now) {
        State s = states.computeIfAbsent(serverId, id -> new State());
        List<Event> out = new ArrayList<>();
        if (!observation.reachable) {
            s.failures++;
            if (s.failures >= unreachableCount && !s.unreachable) {
                s.unreachable = true;
                add(out, serverId, now, I18n.t("fleet.alert.unreachable", s.failures));
            }
            return Collections.unmodifiableList(out);
        }
        s.failures = 0;
        if (s.unreachable) {
            s.unreachable = false;
            add(out, serverId, now, I18n.t("fleet.alert.reachable"));
        }
        String power = normalized(observation.power);
        if (power != null && s.power != null && !power.equals(s.power)) {
            add(out, serverId, now, I18n.t("fleet.alert.power", s.power, power));
        }
        if (power != null) s.power = power;
        boolean degraded = observation.health != null && (observation.health.equalsIgnoreCase("WARNING")
                || observation.health.equalsIgnoreCase("FAILED") || observation.health.equalsIgnoreCase("CRITICAL")
                || observation.health.equalsIgnoreCase("DEGRADED"));
        if (degraded != s.degraded) {
            add(out, serverId, now, I18n.t(degraded ? "fleet.alert.health_degraded" : "fleet.alert.health_restored"));
            s.degraded = degraded;
        }
        boolean hot = observation.temperatureC != null && Double.isFinite(observation.temperatureC)
                && observation.temperatureC > thresholdC;
        if (hot != s.hot) {
            add(out, serverId, now, hot ? I18n.t("fleet.alert.temperature_high", observation.temperatureC)
                    : I18n.t("fleet.alert.temperature_normal"));
            s.hot = hot;
        }
        return Collections.unmodifiableList(out);
    }

    private static String normalized(String p) {
        if (p == null) return null;
        String v = p.trim().toUpperCase(java.util.Locale.ROOT);
        return v.isEmpty() || v.equals("UNKNOWN") ? null : v;
    }
    private static void add(List<Event> events, String id, Instant time, String text) {
        events.add(new Event(time, id, text));
    }
}
