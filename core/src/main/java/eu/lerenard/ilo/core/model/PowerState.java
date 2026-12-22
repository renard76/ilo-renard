package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.Locale;
import org.w3c.dom.Element;

/** État d'alimentation du serveur ({@code GET_HOST_POWER_STATUS}). */
public final class PowerState {
    private final String raw;
    private final Boolean on;

    PowerState(String raw) {
        this.raw = raw;
        this.on = raw.toUpperCase(Locale.ROOT).equals("ON") ? Boolean.TRUE
                : raw.toUpperCase(Locale.ROOT).equals("OFF") ? Boolean.FALSE : null;
    }

    /** Valeur brute reçue ({@code ON}, {@code OFF}, …). */
    public String raw() {
        return raw;
    }

    /** Vrai si allumé. */
    public boolean isOn() {
        return Boolean.TRUE.equals(on);
    }

    /** Vrai si éteint ; faux et {@link #isOn()} faux pour un état non reconnu. */
    public boolean isOff() {
        return Boolean.FALSE.equals(on);
    }

    /** Vrai si la valeur est {@code ON} ou {@code OFF}. */
    public boolean isKnown() {
        return on != null;
    }

    public static PowerState parse(RibclResult r) throws CommandFailedException {
        Element e = Xml.require(r, "GET_HOST_POWER");
        String v = Xml.attr(e, "HOST_POWER").trim();
        if (v.isEmpty()) {
            throw new CommandFailedException(null, Messages.t("core.model.power_missing"));
        }
        return new PowerState(v);
    }

    @Override
    public String toString() {
        return "PowerState[" + raw + "]";
    }
}
