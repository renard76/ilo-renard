package eu.lerenard.ilo;

import static org.junit.Assert.assertEquals;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class AlertRulesTest {
    @Test public void alertsOnlyOnTransitionsAndReportsRecovery() {
        AlertRules.State healthy = new AlertRules.State("ON", 0, 40, 0, true);
        AlertRules.Result degraded = AlertRules.evaluate(healthy, new AlertRules.State("OFF", 1, 81, 0, true), 80);
        assertEquals(Arrays.asList(AlertRules.Type.POWER_CHANGED, AlertRules.Type.HEALTH_DEGRADED,
                AlertRules.Type.TEMPERATURE_HIGH), types(degraded));
        assertEquals(0, AlertRules.evaluate(degraded.state, new AlertRules.State("OFF", 1, 82, 0, true), 80).alerts.size());
        AlertRules.Result critical = AlertRules.evaluate(degraded.state, new AlertRules.State("OFF", 2, 82, 0, true), 80);
        assertEquals(Arrays.asList(AlertRules.Type.HEALTH_CRITICAL), types(critical));
        assertEquals(Arrays.asList(AlertRules.Type.HEALTH_DEGRADED),
                types(AlertRules.evaluate(critical.state, new AlertRules.State("OFF", 1, 82, 0, true), 80)));
        AlertRules.Result recovered = AlertRules.evaluate(degraded.state, healthy, 80);
        assertEquals(Arrays.asList(AlertRules.Type.POWER_CHANGED, AlertRules.Type.HEALTH_RECOVERED,
                AlertRules.Type.TEMPERATURE_RECOVERED), types(recovered));
    }

    @Test public void unreachableAlertIsDeduplicatedAndRecoveryReported() {
        AlertRules.State state = new AlertRules.State("ON", 0, 40, 0, true);
        for (int i = 0; i < 2; i++) {
            AlertRules.Result failed = AlertRules.evaluate(state, new AlertRules.State(null, 0, Double.NaN, 0, false), 80);
            assertEquals(0, failed.alerts.size()); state = failed.state;
        }
        AlertRules.Result third = AlertRules.evaluate(state, new AlertRules.State(null, 0, Double.NaN, 0, false), 80);
        assertEquals(Arrays.asList(AlertRules.Type.UNREACHABLE), types(third));
        assertEquals(0, AlertRules.evaluate(third.state, new AlertRules.State(null, 0, Double.NaN, 0, false), 80).alerts.size());
        assertEquals(Arrays.asList(AlertRules.Type.RECONNECTED),
                types(AlertRules.evaluate(third.state, new AlertRules.State("ON", 0, 40, 0, true), 80)));
    }

    private static List<AlertRules.Type> types(AlertRules.Result result) {
        List<AlertRules.Type> types = new ArrayList<>();
        for (AlertRules.Alert alert : result.alerts) types.add(alert.type);
        return types;
    }
}
