package org.metricshub.ipmi.client;

import java.nio.charset.StandardCharsets;
import org.metricshub.ipmi.core.coding.commands.sdr.GetSensorReadingResponseData;
import org.metricshub.ipmi.core.coding.commands.sdr.SensorState;
import org.metricshub.ipmi.core.coding.commands.sdr.record.SensorRecord;

/**
 * Fabrique de {@link Sensor} à partir d'octets synthétiques (enregistrement SDR « Full Sensor » et réponse
 * Get Sensor Reading). Placée dans le paquet de la bibliothèque, dont le constructeur de {@code Sensor} n'est pas
 * public ; ne sert qu'aux tests hors ligne.
 */
public final class SyntheticSensors {
    private SyntheticSensors() {
    }

    /**
     * Capteur analogique linéaire à seuils (type d'événement 01h), facteurs M=1, B=0, R=0.
     *
     * @param sensorType code du type de capteur IPMI (01h température, 02h tension, 04h ventilateur)
     * @param unit code de l'unité de base (01h °C, 04h V, 12h tr/min)
     * @param percentage bit « pourcentage »
     */
    public static Sensor analog(String name, int sensorType, int unit, boolean percentage, int rawReading,
            SensorState state, boolean valid) {
        byte[] id = name.getBytes(StandardCharsets.US_ASCII);
        byte[] rec = new byte[48 + id.length];
        rec[0] = 1;
        rec[2] = 0x51;
        rec[3] = 0x01; // Full Sensor Record
        rec[4] = (byte) (rec.length - 5);
        rec[5] = 0x20;
        rec[7] = 0x31; // numéro de capteur
        rec[8] = 0x03; // entité : processeur
        rec[9] = 0x01;
        rec[11] = 0x04; // seuils lisibles
        rec[12] = (byte) sensorType;
        rec[13] = 0x01; // seuil
        rec[18] = 0x38;
        rec[20] = (byte) (percentage ? 0x01 : 0x00); // non signé
        rec[21] = (byte) unit;
        rec[24] = 0x01; // M = 1
        rec[47] = (byte) (0xC0 | id.length);
        System.arraycopy(id, 0, rec, 48, id.length);
        SensorRecord record = SensorRecord.populateSensorRecord(rec);

        GetSensorReadingResponseData reading = new GetSensorReadingResponseData();
        reading.setSensorReading((byte) rawReading);
        reading.setSensorStateValid(valid);
        reading.setScanningEnabled(true);
        reading.setSensorState(state);
        reading.setStatesAsserted(new boolean[0]);
        reading.setRaw(new byte[] {0, 0, (byte) rawReading, 0});
        return Sensor.of((org.metricshub.ipmi.core.coding.commands.sdr.record.AbstractSensorRecord) record, reading,
                null, null);
    }
}
