package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.w3c.dom.Element;

/**
 * Santé matérielle ({@code GET_EMBEDDED_HEALTH}). Tolère les différences iLO 2 / iLO 3 : sections
 * absentes (l'iLO 2 ne renvoie ni processeurs, ni mémoire, ni NIC), noms de balises variables
 * ({@code NIC_INFOMATION} [sic], {@code MEMORY_COMPONENTS} ou {@code MEMORY_DETAILS}…). Les
 * éléments inconnus sont ignorés.
 */
public final class HealthReport {

    /** État d'un composant, pour la couleur d'affichage. */
    public enum Status {
        OK,
        /** Dégradé, avertissement ({@code Degraded}, {@code Caution}, {@code Warning}). */
        WARNING,
        /** En panne ({@code Failed}, {@code Critical}). */
        FAILED,
        /** Absent ({@code Not Installed}, {@code Not Present}). */
        ABSENT,
        /** Inconnu ou non renseigné ({@code Other}, serveur éteint…). */
        UNKNOWN;

        public static Status of(String raw) {
            if (raw == null) {
                return UNKNOWN;
            }
            String s = raw.trim().toLowerCase(Locale.ROOT);
            if (s.equals("ok") || s.equals("good") || s.startsWith("good,") || s.equals("normal")) {
                return OK;
            }
            if (s.contains("not installed") || s.contains("not present") || s.equals("absent")) {
                return ABSENT;
            }
            if (s.contains("fail") || s.contains("critical") || s.equals("bad")) {
                return FAILED;
            }
            if (s.contains("degrad") || s.contains("caution") || s.contains("warn")
                    || (s.contains("redundan") && s.contains("lost"))) {
                return WARNING;
            }
            return UNKNOWN;
        }
    }

    /** Ventilateur. */
    public static final class Fan {
        private final String label;
        private final String zone;
        private final String statusText;
        private final Integer speed;
        private final String unit;

        Fan(String label, String zone, String statusText, Integer speed, String unit) {
            this.label = label;
            this.zone = zone;
            this.statusText = statusText;
            this.speed = speed;
            this.unit = unit;
        }

        public String label() {
            return label;
        }

        public String zone() {
            return zone;
        }

        public String statusText() {
            return statusText;
        }

        public Status status() {
            return Status.of(statusText);
        }

        /** Vitesse, ou {@code null} si illisible. */
        public Integer speed() {
            return speed;
        }

        /** Unité de {@link #speed()} (généralement {@code Percentage}). */
        public String unit() {
            return unit;
        }
    }

    /** Sonde de température (valeurs {@code null} quand l'iLO renvoie {@code N/A}). */
    public static final class Temperature {
        private final String label;
        private final String location;
        private final String statusText;
        private final Integer current;
        private final Integer caution;
        private final Integer critical;
        private final String unit;

        Temperature(String label, String location, String statusText, Integer current, Integer caution,
                Integer critical, String unit) {
            this.label = label;
            this.location = location;
            this.statusText = statusText;
            this.current = current;
            this.caution = caution;
            this.critical = critical;
            this.unit = unit;
        }

        public String label() {
            return label;
        }

        public String location() {
            return location;
        }

        public String statusText() {
            return statusText;
        }

        public Status status() {
            return Status.of(statusText);
        }

        public Integer current() {
            return current;
        }

        public Integer caution() {
            return caution;
        }

        public Integer critical() {
            return critical;
        }

        public String unit() {
            return unit;
        }
    }

    /**
     * Composant générique (alimentation, VRM, processeur, mémoire, NIC, disque, firmware) : un
     * libellé, un état et les propriétés {@code NOM → VALUE} de ses enfants.
     */
    public static final class Component {
        private final String label;
        private final String statusText;
        private final Map<String, String> properties;

        Component(String label, String statusText, Map<String, String> properties) {
            this.label = label;
            this.statusText = statusText;
            this.properties = Collections.unmodifiableMap(properties);
        }

        public String label() {
            return label;
        }

        /** État brut, chaîne vide si le composant n'en a pas. */
        public String statusText() {
            return statusText;
        }

        public Status status() {
            return statusText.isEmpty() ? Status.UNKNOWN : Status.of(statusText);
        }

        /** Propriétés dans l'ordre du document, noms de balises d'origine. */
        public Map<String, String> properties() {
            return properties;
        }

        public String property(String name) {
            return properties.get(name);
        }
    }

    private final List<Fan> fans;
    private final List<Temperature> temperatures;
    private final List<Component> powerSupplies;
    private final Map<String, String> powerSummary;
    private final List<Component> vrms;
    private final List<Component> processors;
    private final List<Component> memory;
    private final List<Component> nics;
    private final List<Component> storage;
    private final List<Component> firmware;
    private final Map<String, String> glance;

    private HealthReport(List<Fan> fans, List<Temperature> temperatures, List<Component> powerSupplies,
            Map<String, String> powerSummary, List<Component> vrms, List<Component> processors,
            List<Component> memory, List<Component> nics, List<Component> storage, List<Component> firmware,
            Map<String, String> glance) {
        this.fans = Collections.unmodifiableList(fans);
        this.temperatures = Collections.unmodifiableList(temperatures);
        this.powerSupplies = Collections.unmodifiableList(powerSupplies);
        this.powerSummary = Collections.unmodifiableMap(powerSummary);
        this.vrms = Collections.unmodifiableList(vrms);
        this.processors = Collections.unmodifiableList(processors);
        this.memory = Collections.unmodifiableList(memory);
        this.nics = Collections.unmodifiableList(nics);
        this.storage = Collections.unmodifiableList(storage);
        this.firmware = Collections.unmodifiableList(firmware);
        this.glance = Collections.unmodifiableMap(glance);
    }

    public List<Fan> fans() {
        return fans;
    }

    public List<Temperature> temperatures() {
        return temperatures;
    }

    public List<Component> powerSupplies() {
        return powerSupplies;
    }

    /** Résumé d'alimentation iLO 3 ({@code PRESENT_POWER_READING}, mode d'efficacité…), sinon vide. */
    public Map<String, String> powerSummary() {
        return powerSummary;
    }

    public List<Component> vrms() {
        return vrms;
    }

    public List<Component> processors() {
        return processors;
    }

    public List<Component> memory() {
        return memory;
    }

    public List<Component> nics() {
        return nics;
    }

    /** Disques et contrôleurs ({@code DRIVES} / {@code STORAGE}). */
    public List<Component> storage() {
        return storage;
    }

    /** Versions de firmware ({@code FIRMWARE_INFORMATION}), nom dans {@link Component#label()}. */
    public List<Component> firmware() {
        return firmware;
    }

    /**
     * « Santé en un coup d'œil » : clé {@code FANS}, {@code TEMPERATURE}, {@code VRM},
     * {@code POWER_SUPPLIES}, {@code DRIVE} → état brut ; clés {@code FANS_REDUNDANCY} et
     * {@code POWER_SUPPLIES_REDUNDANCY} pour la redondance.
     */
    public Map<String, String> glance() {
        return glance;
    }

    /** Sonde la plus chaude parmi celles qui ont une lecture, ou {@code null} si aucune. */
    public Temperature hottest() {
        Temperature best = null;
        for (Temperature t : temperatures) {
            if (t.current() != null && (best == null || t.current() > best.current())) {
                best = t;
            }
        }
        return best;
    }

    /** Pire état de la vue d'ensemble : {@code FAILED} > {@code WARNING} > {@code OK} > {@code UNKNOWN}. */
    public Status overall() {
        Status worst = Status.UNKNOWN;
        for (Map.Entry<String, String> e : glance.entrySet()) {
            if (e.getKey().endsWith("_REDUNDANCY")) {
                continue;
            }
            Status s = Status.of(e.getValue());
            if (s == Status.FAILED) {
                return Status.FAILED;
            }
            if (s == Status.WARNING) {
                worst = Status.WARNING;
            } else if (s == Status.OK && worst == Status.UNKNOWN) {
                worst = Status.OK;
            }
        }
        return worst;
    }

    public static HealthReport parse(RibclResult r) throws CommandFailedException {
        Element root = Xml.require(r, "GET_EMBEDDED_HEALTH_DATA");

        List<Fan> fans = new ArrayList<>();
        Element fansEl = Xml.child(root, "FANS");
        if (fansEl != null) {
            for (Element f : Xml.children(fansEl, "FAN")) {
                Element sp = Xml.child(f, "SPEED");
                fans.add(new Fan(
                        Xml.value(f, "LABEL", ""),
                        Xml.value(f, "ZONE", ""),
                        Xml.value(f, "STATUS", ""),
                        Xml.integer(Xml.value(f, "SPEED")),
                        sp == null ? "" : Xml.attr(sp, "UNIT")));
            }
        }

        List<Temperature> temps = new ArrayList<>();
        Element tempEl = Xml.child(root, "TEMPERATURE");
        if (tempEl != null) {
            for (Element t : Xml.children(tempEl, "TEMP")) {
                Element cur = Xml.child(t, "CURRENTREADING");
                temps.add(new Temperature(
                        Xml.value(t, "LABEL", ""),
                        Xml.value(t, "LOCATION", ""),
                        Xml.value(t, "STATUS", ""),
                        Xml.integer(Xml.value(t, "CURRENTREADING")),
                        Xml.integer(Xml.value(t, "CAUTION")),
                        Xml.integer(Xml.value(t, "CRITICAL")),
                        cur == null ? "" : Xml.attr(cur, "UNIT")));
            }
        }

        List<Component> supplies = new ArrayList<>();
        Map<String, String> powerSummary = new LinkedHashMap<>();
        Element psEl = Xml.child(root, "POWER_SUPPLIES");
        if (psEl != null) {
            for (Element c : Xml.children(psEl)) {
                if (c.getTagName().equals("SUPPLY")) {
                    supplies.add(component(c, "LABEL"));
                } else if (c.getTagName().equals("POWER_SUPPLY_SUMMARY")) {
                    for (Element s : Xml.children(c)) {
                        powerSummary.put(s.getTagName(), Xml.attr(s, "VALUE").trim());
                    }
                }
            }
        }

        List<Component> vrms = new ArrayList<>();
        Element vrmEl = Xml.child(root, "VRM");
        if (vrmEl != null) {
            for (Element c : Xml.children(vrmEl)) {
                vrms.add(component(c, "LABEL"));
            }
        }

        List<Component> procs = new ArrayList<>();
        Element procEl = Xml.child(root, "PROCESSORS");
        if (procEl != null) {
            for (Element c : Xml.children(procEl, "PROCESSOR")) {
                procs.add(component(c, "LABEL"));
            }
        }

        List<Component> memory = new ArrayList<>();
        Element memEl = Xml.child(root, "MEMORY");
        if (memEl != null) {
            for (Element group : Xml.children(memEl)) {
                String g = group.getTagName();
                if (g.equals("MEMORY_COMPONENTS")) {
                    for (Element c : Xml.children(group)) {
                        memory.add(component(c, "MEMORY_LOCATION"));
                    }
                } else if (g.equals("MEMORY_DETAILS")) {
                    for (Element module : Xml.children(group)) {
                        if (Xml.child(module, "SOCKET") != null) {
                            memory.add(component(module, "SOCKET", module.getTagName()));
                        }
                    }
                }
            }
        }

        List<Component> nics = new ArrayList<>();
        Element nicEl = Xml.child(root, "NIC_INFOMATION");
        if (nicEl == null) {
            nicEl = Xml.child(root, "NIC_INFORMATION");
        }
        if (nicEl != null) {
            for (Element c : Xml.children(nicEl)) {
                nics.add(component(c, "NETWORK_PORT"));
            }
        }

        List<Component> storage = new ArrayList<>();
        for (String tag : new String[] {"DRIVES", "STORAGE"}) {
            Element el = Xml.child(root, tag);
            if (el != null) {
                for (Element c : Xml.children(el)) {
                    if (c.getTagName().equals("BACKPLANE")) {
                        backplane(c, storage);
                    } else {
                        storage.add(component(c, "LABEL", c.getTagName()));
                    }
                }
            }
        }

        List<Component> firmware = new ArrayList<>();
        Element fwEl = Xml.child(root, "FIRMWARE_INFORMATION");
        if (fwEl != null) {
            for (Element c : Xml.children(fwEl)) {
                firmware.add(component(c, "FIRMWARE_NAME"));
            }
        }

        Map<String, String> glance = new LinkedHashMap<>();
        Element gEl = Xml.child(root, "HEALTH_AT_A_GLANCE");
        if (gEl != null) {
            for (Element c : Xml.children(gEl)) {
                String tag = c.getTagName();
                if (Xml.hasAttr(c, "STATUS")) {
                    glance.put(tag, Xml.attr(c, "STATUS").trim());
                }
                if (Xml.hasAttr(c, "REDUNDANCY")) {
                    glance.put(tag + "_REDUNDANCY", Xml.attr(c, "REDUNDANCY").trim());
                }
            }
        }

        return new HealthReport(fans, temps, supplies, powerSummary, vrms, procs, memory, nics, storage, firmware,
                glance);
    }

    /**
     * Fond de panier iLO 2 : suite plate {@code FIRMWARE, ENCLOSURE, DRIVE BAY=n, PRODUCT ID=…,
     * DRIVE_STATUS, UID LED=…} répétée par baie ; un composant par baie.
     */
    private static void backplane(Element bp, List<Component> out) {
        String firmware = "";
        String enclosure = "";
        Map<String, String> cur = null;
        for (Element c : Xml.children(bp)) {
            switch (c.getTagName()) {
                case "FIRMWARE":
                    firmware = Xml.attr(c, "VERSION");
                    break;
                case "ENCLOSURE":
                    enclosure = Xml.attr(c, "ADDR");
                    break;
                case "DRIVE":
                    if (cur != null) {
                        out.add(drive(cur));
                    }
                    cur = new LinkedHashMap<>();
                    cur.put("BAY", Xml.attr(c, "BAY"));
                    cur.put("ENCLOSURE_ADDR", enclosure);
                    cur.put("BACKPLANE_FIRMWARE", firmware);
                    break;
                case "PRODUCT":
                    if (cur != null) {
                        cur.put("PRODUCT_ID", Xml.attr(c, "ID").trim());
                    }
                    break;
                case "DRIVE_STATUS":
                    if (cur != null) {
                        cur.put("STATUS", Xml.attr(c, "VALUE").trim());
                    }
                    break;
                case "UID":
                    if (cur != null) {
                        cur.put("UID_LED", Xml.attr(c, "LED"));
                    }
                    break;
                default:
                    break;
            }
        }
        if (cur != null) {
            out.add(drive(cur));
        }
    }

    private static Component drive(Map<String, String> props) {
        String status = props.get("STATUS");
        return new Component("Baie " + props.get("BAY"), status == null ? "" : status, props);
    }

    private static Component component(Element e, String labelTag) {
        return component(e, labelTag, e.getTagName());
    }

    private static Component component(Element e, String labelTag, String fallbackLabel) {
        Map<String, String> props = new LinkedHashMap<>();
        for (Element c : Xml.children(e)) {
            if (Xml.hasAttr(c, "VALUE")) {
                props.put(c.getTagName(), Xml.attr(c, "VALUE").trim());
            }
        }
        String label = props.get(labelTag);
        if (label == null || label.isEmpty()) {
            label = fallbackLabel;
        }
        String status = props.get("STATUS");
        return new Component(label, status == null ? "" : status, props);
    }
}
