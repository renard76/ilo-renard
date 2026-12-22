package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Element;

/** Inventaire SMBIOS du serveur ({@code GET_HOST_DATA}) : enregistrements typés et leurs champs. */
public final class HostData {

    /** Un enregistrement SMBIOS : numéro de type et champs {@code nom → valeur}. */
    public static final class Record {
        private final int type;
        private final Map<String, String> fields;

        Record(int type, Map<String, String> fields) {
            this.type = type;
            this.fields = Collections.unmodifiableMap(fields);
        }

        /** Type SMBIOS : 0 BIOS, 1 système, 4 processeur, 17 barrette mémoire… */
        public int type() {
            return type;
        }

        public Map<String, String> fields() {
            return fields;
        }

        public String field(String name) {
            return fields.get(name);
        }
    }

    private final List<Record> records;

    private HostData(List<Record> records) {
        this.records = Collections.unmodifiableList(records);
    }

    public List<Record> records() {
        return records;
    }

    /** Enregistrements d'un type donné. */
    public List<Record> ofType(int type) {
        List<Record> out = new ArrayList<>();
        for (Record r : records) {
            if (r.type == type) {
                out.add(r);
            }
        }
        return out;
    }

    /** Nom du produit (enregistrement système, type 1), ou {@code null}. */
    public String productName() {
        List<Record> sys = ofType(1);
        return sys.isEmpty() ? null : sys.get(0).field("Product Name");
    }

    public static HostData parse(RibclResult r) throws CommandFailedException {
        Element root = Xml.require(r, "GET_HOST_DATA");
        List<Record> out = new ArrayList<>();
        for (Element rec : Xml.children(root, "SMBIOS_RECORD")) {
            Integer t = Xml.integer(Xml.attr(rec, "TYPE"));
            if (t == null) {
                continue;
            }
            Map<String, String> f = new LinkedHashMap<>();
            for (Element fe : Xml.children(rec, "FIELD")) {
                String n = Xml.attr(fe, "NAME");
                if (!f.containsKey(n)) {
                    f.put(n, Xml.attr(fe, "VALUE").trim());
                }
            }
            out.add(new Record(t, f));
        }
        return new HostData(out);
    }
}
