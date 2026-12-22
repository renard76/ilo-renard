package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.catalog.Catalog;
import eu.lerenard.ilo.core.catalog.CatalogCommand;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Actions d'alimentation proposées (toujours avec confirmation à deux temps), d'après le catalogue RIBCL. */
final class PowerActions {
    /** Une action d'alimentation. */
    static final class Action {
        final String label;
        final String description;
        final String command;
        final Map<String, String> values;

        Action(String label, String description, String command, Map<String, String> values) {
            this.label = label;
            this.description = description;
            this.command = command;
            this.values = values;
        }

        /** Bloc RIBCL {@code <SERVER_INFO MODE="write">…</SERVER_INFO>}, construit par le catalogue. */
        String block() {
            CatalogCommand c = Catalog.load().find("SERVER_INFO", command, "write");
            if (c == null) {
                throw new IllegalStateException("Commande absente du catalogue : " + command);
            }
            return c.buildBlock(values);
        }

        boolean supports(Generation g) {
            CatalogCommand c = Catalog.load().find("SERVER_INFO", command, "write");
            return c != null && c.supports(g);
        }
    }

    private static final List<Action> ALL = Collections.unmodifiableList(buildAll());

    private PowerActions() {
    }

    private static List<Action> buildAll() {
        List<Action> l = new ArrayList<>();
        l.add(new Action(I18n.t("pa.actions.power_on"), I18n.t("pa.actions.power_on_desc"), "SET_HOST_POWER",
                Collections.singletonMap("HOST_POWER", "Yes")));
        l.add(new Action(I18n.t("pa.actions.press"), I18n.t("pa.actions.press_desc"),
                "PRESS_PWR_BTN", Collections.emptyMap()));
        l.add(new Action(I18n.t("pa.actions.hold"), I18n.t("pa.actions.hold_desc"),
                "HOLD_PWR_BTN", Collections.emptyMap()));
        l.add(new Action(I18n.t("pa.actions.reset"), I18n.t("pa.actions.reset_desc"),
                "RESET_SERVER", Collections.emptyMap()));
        l.add(new Action(I18n.t("pa.actions.cold_boot"), I18n.t("pa.actions.cold_boot_desc"),
                "COLD_BOOT_SERVER", Collections.emptyMap()));
        l.add(new Action(I18n.t("pa.actions.power_off"), I18n.t("pa.actions.power_off_desc"), "SET_HOST_POWER",
                Collections.singletonMap("HOST_POWER", "No")));
        return l;
    }

    static List<Action> all() {
        return ALL;
    }

    static List<Action> forGeneration(Generation g) {
        List<Action> out = new ArrayList<>();
        for (Action a : ALL) {
            if (a.supports(g)) {
                out.add(a);
            }
        }
        return out;
    }
}
