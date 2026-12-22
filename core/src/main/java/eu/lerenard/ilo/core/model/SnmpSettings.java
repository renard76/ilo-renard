package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Réglages SNMP et Insight Manager ({@code GET_SNMP_IM_SETTINGS}). */
public final class SnmpSettings {
    private final ValueMap map;
    private final List<String> addresses;

    private SnmpSettings(ValueMap map) {
        this.map = map;
        List<String> a = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            String v = map.get("SNMP_ADDRESS_" + i);
            if (v != null) {
                a.add(v);
            }
        }
        this.addresses = Collections.unmodifiableList(a);
    }

    /** Destinations d'alertes {@code SNMP_ADDRESS_1..3} (chaînes vides conservées). */
    public List<String> alertDestinations() {
        return addresses;
    }

    public Boolean ribTraps() {
        return map.bool("RIB_TRAPS");
    }

    public Boolean osTraps() {
        return map.bool("OS_TRAPS");
    }

    public Boolean snmpPassthrough() {
        return map.bool("SNMP_PASSTHROUGH_STATUS");
    }

    /** Adresse des agents Web ({@code WEB_AGENT_IP_ADDRESS}). */
    public String webAgentAddress() {
        return map.get("WEB_AGENT_IP_ADDRESS");
    }

    /** Masque de sécurité CIM : 1 aucun, 2 bas, 3 moyen, 4 haut. */
    public Integer cimSecurityMask() {
        return map.integer("CIM_SECURITY_MASK");
    }

    public Map<String, String> all() {
        return map.values();
    }

    public static SnmpSettings parse(RibclResult r) throws CommandFailedException {
        return new SnmpSettings(ValueMap.parse(r, "GET_SNMP_IM_SETTINGS"));
    }
}
