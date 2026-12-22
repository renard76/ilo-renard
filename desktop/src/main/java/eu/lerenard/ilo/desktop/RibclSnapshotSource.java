package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Detect;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.model.CommandFailedException;
import eu.lerenard.ilo.core.model.FirmwareInfo;
import eu.lerenard.ilo.core.model.HealthReport;
import eu.lerenard.ilo.core.model.PowerReadings;
import eu.lerenard.ilo.core.model.PowerState;
import eu.lerenard.ilo.core.model.Readings;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/** Lectures RIBCL en lecture seule d'un iLO 2 ou 3 : alimentation, santé, consommation. */
final class RibclSnapshotSource implements SnapshotSource {
    static final String CORE_READ = "<RIB_INFO MODE=\"read\"><GET_FW_VERSION/></RIB_INFO>"
            + "<SERVER_INFO MODE=\"read\"><GET_SERVER_NAME/><GET_HOST_POWER_STATUS/><GET_UID_STATUS/>"
            + "<GET_SERVER_POWER_ON_TIME/>%s</SERVER_INFO>";
    static final String HEALTH_READ = "<SERVER_INFO MODE=\"read\"><GET_EMBEDDED_HEALTH/></SERVER_INFO>";
    static final String POWER_READ = "<SERVER_INFO MODE=\"read\"><GET_POWER_READINGS/></SERVER_INFO>";
    private static final long UNSUPPORTED_RETRY_MS = TimeUnit.MINUTES.toMillis(2);

    private final Generation generation;
    private final SessionFactory factory;
    private long readingsRetryAt;
    private boolean modelProbed;
    private String detectedModel;

    private final Function<String, String> modelProbe;

    RibclSnapshotSource(Generation generation, SessionFactory factory) {
        this(generation, factory, RibclSnapshotSource::detectModel);
    }

    /** {@code modelProbe} donne le modèle d'après l'hôte (l'iLO 2 n'a pas de {@code GET_PRODUCT_NAME}). */
    RibclSnapshotSource(Generation generation, SessionFactory factory, Function<String, String> modelProbe) {
        this.generation = generation;
        this.factory = factory;
        this.modelProbe = modelProbe;
    }

    @Override
    public int refreshSeconds() {
        return generation == Generation.ILO3 ? 15 : 30;
    }

    @Override
    public Snapshot read(IloServer server, Snapshot previous) throws IOException {
        Snapshot.Builder b = Snapshot.builder(previous);
        IloSession s = factory.open(server);
        try {
            core(s, b);
            secondary(s, b);
        } finally {
            s.close();
        }
        return b.build();
    }

    private void core(IloSession s, Snapshot.Builder b) throws IOException {
        RibclResult r = s.ribcl(String.format(CORE_READ, generation == Generation.ILO3 ? "<GET_PRODUCT_NAME/>" : ""));
        RibclResult.Status err = r.error();
        if (err != null) {
            throw new CommandFailedException(err.code, err.message);
        }
        b.power(PowerState.parse(r).raw());
        try {
            b.firmware(FirmwareInfo.parse(r));
        } catch (CommandFailedException e) {
            b.warn(I18n.f("Firmware : ") + e.getMessage());
        }
        try {
            b.serverName(Readings.serverName(r));
        } catch (CommandFailedException ignored) {
            // nom du serveur facultatif
        }
        try {
            b.uid(Readings.uidOn(r) ? "ON" : "OFF");
        } catch (CommandFailedException ignored) {
            b.uid(null);
        }
        try {
            b.powerOnMinutes(Readings.powerOnMinutes(r));
        } catch (CommandFailedException ignored) {
            b.powerOnMinutes(null);
        }
        String model = null;
        if (generation == Generation.ILO3) {
            try {
                model = Readings.productName(r);
            } catch (CommandFailedException ignored) {
                // repli ci-dessous
            }
        }
        if (model == null || model.isEmpty()) {
            b.model(probeModel(s.server().host));
        } else {
            b.model(model);
        }
    }

    /** Santé et consommation ; une erreur de transport interrompt la suite (avertissement, données précédentes gardées). */
    private void secondary(IloSession s, Snapshot.Builder b) {
        HealthReport health = b.health;
        try {
            health = HealthReport.parse(s.ribcl(HEALTH_READ));
            b.health(health);
        } catch (CommandFailedException e) {
            if (!e.isUnsupported()) {
                b.warn(I18n.f("Santé : {0}", e.getMessage()));
            }
        } catch (IOException e) {
            b.warn(I18n.f("Santé : {0}", e.getMessage()));
            return;
        }
        PowerReadings fromHealth = PowerReadings.fromHealth(health);
        PowerReadings direct = null;
        boolean needDirect = fromHealth == null || !fromHealth.hasPresent();
        long now = System.currentTimeMillis();
        if (needDirect && now >= readingsRetryAt) {
            try {
                direct = PowerReadings.parse(s.ribcl(POWER_READ));
            } catch (CommandFailedException e) {
                if (e.isUnsupported()) {
                    readingsRetryAt = now + UNSUPPORTED_RETRY_MS;
                } else {
                    b.warn(I18n.f("Consommation : ") + e.getMessage());
                }
            } catch (IOException e) {
                b.warn(I18n.f("Consommation : ") + e.getMessage());
                return;
            }
        }
        b.readings(direct);
        Watts w = Watts.pick(direct, fromHealth, "OFF".equalsIgnoreCase(b.power));
        b.watts(w.value, w.average);
    }

    private String probeModel(String host) {
        if (!modelProbed) {
            modelProbed = true;
            detectedModel = modelProbe.apply(host);
        }
        return detectedModel;
    }

    private static String detectModel(String host) {
        try {
            return Detect.probe(host).model;
        } catch (IOException ignored) {
            return null; // métadonnée statique : laissée inconnue
        }
    }
}
