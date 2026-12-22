package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * Amorçage : périphérique du prochain démarrage unique et ordre d'amorçage persistant. Noms
 * normalisés en majuscules ({@code NORMAL}, {@code CDROM}, {@code FLOPPY}, {@code HDD}, {@code USB},
 * {@code NETWORK}, {@code RBSU}).
 *
 * <p>Formats gérés : {@code GET_ONE_TIME_BOOT} renvoie {@code <BOOT_TYPE DEVICE="NORMAL"/>} chez
 * l'iLO 2 et {@code <BOOT_TYPE VALUE="Normal"/>} chez l'iLO 3 ; {@code GET_PERSISTENT_BOOT} renvoie
 * des attributs de rang ({@code CDROM="1" FLOPPY="2"…}) chez l'iLO 2 et des éléments
 * {@code <DEVICE value="USB"/>} ordonnés chez l'iLO 3.
 */
public final class BootOrder {
    private final String oneTime;
    private final List<String> persistent;

    public BootOrder(String oneTime, List<String> persistent) {
        this.oneTime = oneTime;
        this.persistent = Collections.unmodifiableList(new ArrayList<>(persistent));
    }

    /** Périphérique du prochain démarrage unique ; {@code NORMAL} si aucun. */
    public String oneTime() {
        return oneTime;
    }

    /** Ordre persistant, premier périphérique essayé en tête. */
    public List<String> persistent() {
        return persistent;
    }

    /** {@code GET_ONE_TIME_BOOT}. */
    public static String parseOneTime(RibclResult r) throws CommandFailedException {
        Element root = Xml.requireAny(r, "GET_ONE_TIME_BOOT", "ONE_TIME_BOOT");
        Element t = Xml.child(root, "BOOT_TYPE");
        if (t == null) {
            throw new CommandFailedException(null, Messages.t("core.model.boot_missing"));
        }
        String v = Xml.hasAttr(t, "DEVICE") ? Xml.attr(t, "DEVICE") : Xml.attr(t, "VALUE");
        return v.trim().toUpperCase(Locale.ROOT);
    }

    /** {@code GET_PERSISTENT_BOOT}. */
    public static List<String> parsePersistent(RibclResult r) throws CommandFailedException {
        Element root = Xml.requireAny(r, "GET_PERSISTENT_BOOT", "PERSISTENT_BOOT");
        List<String> out = new ArrayList<>();
        List<Element> devices = Xml.children(root, "DEVICE");
        if (!devices.isEmpty()) {
            for (Element d : devices) {
                out.add(Xml.attr(d, "VALUE").trim().toUpperCase(Locale.ROOT));
            }
            return Collections.unmodifiableList(out);
        }
        // iLO 2 : un attribut par périphérique dont la valeur est le rang (1 = premier).
        final List<String[]> ranked = new ArrayList<>();
        NamedNodeMap attrs = root.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            Integer rank = Xml.integer(a.getNodeValue());
            if (rank != null) {
                ranked.add(new String[] {a.getNodeName().toUpperCase(Locale.ROOT), Integer.toString(rank)});
            }
        }
        Collections.sort(ranked, (x, y) -> Integer.compare(Integer.parseInt(x[1]), Integer.parseInt(y[1])));
        for (String[] kv : ranked) {
            out.add(kv[0]);
        }
        return Collections.unmodifiableList(out);
    }

    /** Assemble les deux lectures. */
    public static BootOrder parse(RibclResult oneTime, RibclResult persistent) throws CommandFailedException {
        return new BootOrder(parseOneTime(oneTime), parsePersistent(persistent));
    }
}
