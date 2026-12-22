package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;
import java.time.Instant;
import org.junit.Test;

public class AlertRulesTest {
    private static AlertRules.Observation ok(String power, String health, Double temp, boolean reachable) {
        return new AlertRules.Observation(power, health, temp, reachable);
    }
    @Test public void transitionsDeduplicateAndRecover() {
        AlertRules rules = new AlertRules(2); Instant t = Instant.EPOCH;
        assertEquals(0, rules.observe("s", ok("ON", "OK", 60d, true), 70, t).size());
        assertEquals(3, rules.observe("s", ok("OFF", "WARNING", 75d, true), 70, t).size());
        assertEquals(0, rules.observe("s", ok("OFF", "WARNING", 76d, true), 70, t).size());
        assertEquals(2, rules.observe("s", ok("OFF", "OK", 65d, true), 70, t).size());
    }
    @Test public void unreachableAlertsAfterNFailuresAndRecoversOnce() {
        AlertRules rules = new AlertRules(3); Instant t = Instant.EPOCH;
        assertEquals(0, rules.observe("s", ok(null,null,null,false), 70,t).size());
        assertEquals(0, rules.observe("s", ok(null,null,null,false), 70,t).size());
        assertEquals(1, rules.observe("s", ok(null,null,null,false), 70,t).size());
        assertEquals(0, rules.observe("s", ok(null,null,null,false), 70,t).size());
        assertEquals("Serveur de nouveau joignable", rules.observe("s", ok("ON","OK",20d,true),70,t).get(0).message);
    }
}
