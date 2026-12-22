package eu.lerenard.ilo;

import android.os.SystemClock;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.model.PowerReadings;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.w3c.dom.Element;

/** Optional power telemetry appended after the dashboard's normal read-only commands. */
final class DashboardPower {
    private static final String READINGS = "GET_POWER_READINGS";
    private static final String CAP = "GET_POWER_CAP";
    private static final long RETRY_DELAY_MS = TimeUnit.MINUTES.toMillis(2);

    // This instance belongs to one open dashboard of one profile. Only an explicit refusal backs off a probe.
    private long readingsRetryAt;
    private long capRetryAt;
    private boolean probeSeparately;
    private boolean capFirst;

    RibclResult fetch(IloSession session, String prelude, String commands, String lastResponseTag)
            throws IOException {
        long now = SystemClock.elapsedRealtime();
        boolean readings = now >= readingsRetryAt;
        boolean cap = now >= capRetryAt;
        if (probeSeparately && readings && cap) {
            readings = !capFirst;
            cap = capFirst;
            capFirst = !capFirst;
        }
        RibclResult response = session.ribcl(prelude + "<SERVER_INFO MODE=\"read\">" + commands
                + (readings ? "<GET_POWER_READINGS/>" : "") + (cap ? "<GET_POWER_CAP/>" : "")
                + "</SERVER_INFO>");
        Element direct = response.first(READINGS);
        Element capSetting = response.first(CAP);
        boolean missingReadings = readings && direct == null;
        boolean missingCap = cap && capSetting == null;
        boolean ambiguous = false;
        boolean attributed = false;
        for (RibclResult.Status status : response.statuses()) {
            if (status.isZero()) {
                continue;
            }
            SecBaseActivity.RibclError error = SecBaseActivity.error(status);
            if (!error.unsupported || response.first(lastResponseTag) == null
                    || (!missingReadings && !missingCap)) {
                throw error;
            }
            String message = status.message.toUpperCase(Locale.ROOT);
            boolean mentionsReadings = message.contains(READINGS);
            boolean mentionsCap = message.contains(CAP);
            if (missingReadings && !mentionsCap && (mentionsReadings || !missingCap)) {
                readingsRetryAt = now + RETRY_DELAY_MS;
                attributed = true;
            } else if (missingCap && !mentionsReadings && (mentionsCap || !missingReadings)) {
                capRetryAt = now + RETRY_DELAY_MS;
                attributed = true;
            } else if (missingReadings && missingCap) {
                // Isolate uncertain failures across ordinary refreshes instead of additional exchanges.
                ambiguous = true;
            } else {
                throw error;
            }
        }
        if (ambiguous) {
            probeSeparately = true;
        } else if (attributed || direct != null || capSetting != null) {
            probeSeparately = false;
        }
        return response;
    }

    record Sample(long at, Integer present, Integer minimum, Integer average, Integer maximum, String cap) {}

    static Sample sample(RibclResult response, String state) {
        boolean off = "OFF".equalsIgnoreCase(state);
        Element direct = response.first(READINGS);
        PowerReadings readings = direct == null ? null : PowerReadings.fromReadingsElement(direct);
        Integer present = readings == null ? null : measured(readings.presentWatts(), off);
        if (present == null) {
            PowerReadings health = PowerReadings.fromHealthSummary(response.first("POWER_SUPPLY_SUMMARY"));
            // Some iLO report a constant zero in the health summary with no measurement hardware.
            present = health == null ? null : measured(health.presentWatts(), false);
        }
        boolean allowZeroStats = off || present != null
                || (readings != null && (positive(readings.averageWatts()) || positive(readings.maximumWatts())
                        || positive(readings.minimumWatts())));
        Element cap = response.first(CAP);
        return new Sample(SystemClock.elapsedRealtimeNanos(), present,
                readings == null ? null : measured(readings.minimumWatts(), allowZeroStats),
                readings == null ? null : measured(readings.averageWatts(), allowZeroStats),
                readings == null ? null : measured(readings.maximumWatts(), allowZeroStats),
                cap == null ? "" : PowerReadings.fromPowerCapElement(cap));
    }

    private static boolean positive(Integer value) {
        return value != null && value > 0;
    }

    private static Integer measured(Integer value, boolean allowZero) {
        return value != null && (value > 0 || (allowZero && value == 0)) ? value : null;
    }
}
