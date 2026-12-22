package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.lo100.SensorReading;
import eu.lerenard.ilo.core.model.FirmwareInfo;
import eu.lerenard.ilo.core.model.HealthReport;
import eu.lerenard.ilo.core.model.PowerReadings;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Dernier état lu d'un serveur. Immuable ; les champs non relus (erreur partielle) reprennent le précédent. */
public final class Snapshot {
    public final long timeMillis;
    public final String serverName;
    public final String model;
    /** {@code ON}, {@code OFF} ou texte brut de l'iLO ; {@code null} si inconnu. */
    public final String power;
    public final String uid;
    public final Long powerOnMinutes;
    public final FirmwareInfo firmware;
    public final HealthReport health;
    public final PowerReadings readings;
    public final Integer watts;
    public final boolean wattsIsAverage;
    /** Capteurs IPMI (LO100) ; vide pour un iLO. */
    public final List<SensorReading> sensors;
    /** Lectures secondaires échouées pendant ce cycle (les données précédentes sont conservées). */
    public final List<String> warnings;

    private Snapshot(Builder b) {
        this.timeMillis = b.timeMillis;
        this.serverName = b.serverName;
        this.model = b.model;
        this.power = b.power;
        this.uid = b.uid;
        this.powerOnMinutes = b.powerOnMinutes;
        this.firmware = b.firmware;
        this.health = b.health;
        this.readings = b.readings;
        this.watts = b.watts;
        this.wattsIsAverage = b.wattsIsAverage;
        this.sensors = Collections.unmodifiableList(new ArrayList<>(b.sensors));
        this.warnings = Collections.unmodifiableList(new ArrayList<>(b.warnings));
    }

    public boolean isOn() {
        return "ON".equalsIgnoreCase(power);
    }

    public boolean isOff() {
        return "OFF".equalsIgnoreCase(power);
    }

    /** Nouveau constructeur repartant des valeurs de {@code previous} (qui peut être {@code null}). */
    public static Builder builder(Snapshot previous) {
        Builder b = new Builder();
        if (previous != null) {
            b.serverName = previous.serverName;
            b.model = previous.model;
            b.power = previous.power;
            b.uid = previous.uid;
            b.powerOnMinutes = previous.powerOnMinutes;
            b.firmware = previous.firmware;
            b.health = previous.health;
            b.readings = previous.readings;
            b.watts = previous.watts;
            b.wattsIsAverage = previous.wattsIsAverage;
            b.sensors.addAll(previous.sensors);
        }
        b.timeMillis = System.currentTimeMillis();
        return b;
    }

    /** Constructeur de {@link Snapshot}. */
    public static final class Builder {
        long timeMillis;
        String serverName;
        String model;
        String power;
        String uid;
        Long powerOnMinutes;
        FirmwareInfo firmware;
        HealthReport health;
        PowerReadings readings;
        Integer watts;
        boolean wattsIsAverage;
        final List<SensorReading> sensors = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();

        public Builder serverName(String v) {
            serverName = v;
            return this;
        }

        public Builder model(String v) {
            model = v;
            return this;
        }

        public Builder power(String v) {
            power = v;
            return this;
        }

        public Builder uid(String v) {
            uid = v;
            return this;
        }

        public Builder powerOnMinutes(Long v) {
            powerOnMinutes = v;
            return this;
        }

        public Builder firmware(FirmwareInfo v) {
            firmware = v;
            return this;
        }

        public Builder health(HealthReport v) {
            health = v;
            return this;
        }

        public Builder readings(PowerReadings v) {
            readings = v;
            return this;
        }

        public Builder watts(Integer v, boolean average) {
            watts = v;
            wattsIsAverage = average;
            return this;
        }

        public Builder sensors(List<SensorReading> v) {
            sensors.clear();
            sensors.addAll(v);
            return this;
        }

        public Builder warn(String w) {
            warnings.add(w);
            return this;
        }

        public Snapshot build() {
            return new Snapshot(this);
        }
    }
}
