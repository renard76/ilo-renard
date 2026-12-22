package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.lo100.SensorReading;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Textes français du LO100 : la bibliothèque IPMI renvoie ses raisons d'indisponibilité et ses états en anglais ;
 * cette classe les traduit et classe les capteurs comme l'app Android (par type, mesures d'abord).
 */
final class Lo100Texts {
    private static final List<String> TYPE_ORDER = Arrays.asList("Temperature", "Fan", "Voltage", "Current",
            "PowerSupply", "PowerUnit", "Processor", "Memory", "DriveBay", "CoolingDevice", "PhysicalSecurity",
            "Battery", "Chassis");
    private static final Pattern REFUSED = Pattern.compile("(?i)^Get Sensor Reading( Factors)?(?: through the BMC to .*?)? failed: (.*)$");
    private static final Pattern NO_REPLY = Pattern.compile("(?i)^No reply from (.*?) through the BMC");
    private static final Pattern SOFTWARE = Pattern.compile("(?i)^The sensor belongs to system software");

    private Lo100Texts() {
    }

    /** Libellé d'un type IPMI de capteur. */
    static String typeLabel(String type) {
        switch (type == null ? "" : type) {
            case "Temperature":
                return I18n.t("lo100.type.temperatures");
            case "Fan":
                return I18n.t("lo100.type.fans");
            case "Voltage":
                return I18n.t("lo100.type.voltages");
            case "Current":
                return I18n.t("lo100.type.currents");
            case "PowerSupply":
                return I18n.t("lo100.type.powerSupplies");
            case "PowerUnit":
                return I18n.t("lo100.type.powerUnits");
            case "Processor":
                return I18n.t("lo100.type.processors");
            case "Memory":
                return I18n.t("lo100.type.memory");
            case "DriveBay":
                return I18n.t("lo100.type.driveBays");
            case "CoolingDevice":
                return I18n.t("lo100.type.cooling");
            case "PhysicalSecurity":
                return I18n.t("lo100.type.physicalSecurity");
            case "Battery":
                return I18n.t("lo100.type.batteries");
            case "Chassis":
                return I18n.t("lo100.type.chassis");
            default:
                return I18n.t("lo100.type.other", type);
        }
    }

    /** Raison (anglaise, de la bibliothèque IPMI) pour laquelle un capteur n'a pas de mesure, en français clair. */
    static String problem(String p) {
        if (p == null || p.isEmpty()) {
            return null;
        }
        if (p.startsWith("Sensor scanning is disabled")) {
            return I18n.t("lo100.problem.scanningDisabled");
        }
        if (p.startsWith("The reading is not valid yet")) {
            return I18n.t("lo100.problem.notValidYet");
        }
        if (SOFTWARE.matcher(p).find()) {
            return I18n.t("lo100.problem.systemSoftware");
        }
        Matcher m = NO_REPLY.matcher(p);
        if (m.find()) {
            return I18n.t("lo100.problem.noReply", m.group(1));
        }
        m = REFUSED.matcher(p);
        if (m.find()) {
            String why = m.group(2).toLowerCase(Locale.ROOT);
            String head = I18n.t(m.group(1) == null ? "lo100.problem.readRefused"
                    : "lo100.problem.factorsRefused");
            if (why.contains("not present") || why.contains("not found") || why.contains("sensor not present")) {
                return I18n.t("lo100.problem.absent");
            }
            if (why.contains("insufficient privilege")) {
                return I18n.t("lo100.problem.insufficientPrivileges", head);
            }
            if (why.contains("busy") || why.contains("timeout") || why.contains("unavailable")) {
                return I18n.t("lo100.problem.busy", head);
            }
            return I18n.t("lo100.problem.refused", head);
        }
        return I18n.t("lo100.problem.unavailable", p);
    }

    /** État discret décrit par la bibliothèque (anglais), traduit s'il est connu, sinon laissé tel quel. */
    static String state(String s) {
        switch (s == null ? "" : s.trim()) {
            case "Device Present":
                return I18n.t("lo100.state.present");
            case "Device Absent":
                return I18n.t("lo100.state.absent");
            case "Fully Redundant":
                return I18n.t("lo100.state.fullyRedundant");
            case "Redundancy Lost":
                return I18n.t("lo100.state.redundancyLost");
            case "Redundancy Degraded":
                return I18n.t("lo100.state.redundancyDegraded");
            case "Failure detected":
                return I18n.t("lo100.state.failureDetected");
            case "Predictive Failure":
                return I18n.t("lo100.state.predictiveFailure");
            case "Presence detected":
                return I18n.t("lo100.state.presenceDetected");
            case "Unknown":
                return I18n.t("lo100.state.unknown");
            case "State Asserted":
                return I18n.t("lo100.state.asserted");
            case "State Deasserted":
                return I18n.t("lo100.state.deasserted");
            default:
                return s;
        }
    }

    static String statusLabel(SensorReading.Status s) {
        switch (s) {
            case OK:
                return I18n.t("lo100.status.normal");
            case NON_CRITICAL:
                return I18n.t("lo100.status.warning");
            case CRITICAL:
                return I18n.t("lo100.status.critical");
            case NON_RECOVERABLE:
                return I18n.t("lo100.status.nonRecoverable");
            default:
                return I18n.t("lo100.status.unavailable");
        }
    }

    static boolean isFault(SensorReading.Status s) {
        return s == SensorReading.Status.NON_CRITICAL || s == SensorReading.Status.CRITICAL
                || s == SensorReading.Status.NON_RECOVERABLE;
    }

    /** Détail d'une ligne : raison traduite, sinon états traduits. */
    static String detail(SensorReading r) {
        if (r.problem() != null) {
            return problem(r.problem());
        }
        List<String> out = new ArrayList<>();
        for (String s : r.states()) {
            out.add(state(s));
        }
        return String.join(", ", out);
    }

    /** Lecture analogique : valeur présente. */
    static boolean measured(SensorReading r) {
        return r.value() != null;
    }

    /**
     * Ordre d'affichage : mesures d'abord, puis capteurs sans mesure ; dans chaque bloc, types dans l'ordre de
     * l'app Android (températures, ventilateurs, tensions…), puis nom.
     */
    static List<SensorReading> sorted(List<SensorReading> sensors, boolean measured) {
        List<SensorReading> l = new ArrayList<>();
        for (SensorReading r : sensors) {
            if (measured(r) == measured) {
                l.add(r);
            }
        }
        Collections.sort(l, Comparator.<SensorReading>comparingInt(r -> {
            int i = TYPE_ORDER.indexOf(r.type());
            return i < 0 ? TYPE_ORDER.size() : i;
        }).thenComparing(SensorReading::type).thenComparing(SensorReading::name));
        return l;
    }

    /** Résumé : tous normaux, ou nombre de capteurs en défaut. */
    static String summary(List<SensorReading> sensors) {
        int faults = 0;
        for (SensorReading r : sensors) {
            if (isFault(r.status())) {
                faults++;
            }
        }
        return faults == 0 ? I18n.t("lo100.summary.normal")
                : I18n.t("lo100.summary.faults", faults);
    }

    /** Avertissement d'un échec de lecture des capteurs (le message du cœur est déjà en français). */
    static String sensorsWarning(String message) {
        return I18n.t("lo100.sensorsWarning", message == null || message.isEmpty()
                ? I18n.t("lo100.error.unknown") : message);
    }
}
