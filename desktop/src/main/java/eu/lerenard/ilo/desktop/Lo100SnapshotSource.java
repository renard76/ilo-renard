package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.lo100.Lo100Status;
import eu.lerenard.ilo.core.lo100.SensorReading;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/** Lectures IPMI en lecture seule d'un LO100 : alimentation et capteurs ({@link Lo100Status}). */
final class Lo100SnapshotSource implements SnapshotSource {

    @Override
    public int refreshSeconds() {
        return 60; // le balayage du SDR peut durer plusieurs secondes
    }

    @Override
    public Snapshot read(IloServer server, Snapshot previous) throws IOException {
        Snapshot.Builder b = Snapshot.builder(previous);
        b.power(Lo100Status.powerOn(server) ? "ON" : "OFF");
        try {
            List<SensorReading> sensors = Lo100Status.readSensors(server);
            b.sensors(sensors);
            b.watts(totalWatts(sensors), false);
        } catch (IOException e) {
            b.watts(null, false);
            b.warn(Lo100Texts.sensorsWarning(e.getMessage()));
        }
        return b.build();
    }

    /** Consommation si un seul capteur en watts existe, ou si l'un se nomme « total »/« system » ; sinon {@code null}. */
    static Integer totalWatts(List<SensorReading> sensors) {
        SensorReading only = null;
        int count = 0;
        for (SensorReading s : sensors) {
            if ("W".equals(s.unit()) && s.value() != null && s.value() >= 0 && Double.isFinite(s.value())) {
                String n = s.name().toLowerCase(Locale.ROOT);
                if (n.contains("total") || n.contains("system")) {
                    return (int) Math.round(s.value());
                }
                only = s;
                count++;
            }
        }
        return count == 1 ? (int) Math.round(only.value()) : null;
    }
}
