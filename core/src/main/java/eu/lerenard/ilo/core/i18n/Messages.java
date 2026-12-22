package eu.lerenard.ilo.core.i18n;

import java.text.MessageFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.ResourceBundle;

/** Locale-aware messages shared by the platform-independent core. */
public final class Messages {
    private static volatile Locale locale = Locale.getDefault();
    /** Un paquet par zone du cœur (chaque zone a son propriétaire) : le premier qui contient la clé gagne. */
    private static final String[] BUNDLES = {"eu.lerenard.ilo.core.i18n.messages", "eu.lerenard.ilo.core.i18n.kvm",
        "eu.lerenard.ilo.core.i18n.media", "eu.lerenard.ilo.core.i18n.misc"};

    private Messages() { }

    public static void setLocale(Locale value) {
        locale = Objects.requireNonNull(value, "locale");
    }

    public static Locale locale() { return locale; }

    public static String t(String key, Object... args) {
        Locale current = locale;
        String pattern = null;
        Locale bundleLocale = "fr".equals(current.getLanguage()) ? Locale.FRENCH : Locale.ROOT;
        for (String base : BUNDLES) {
            try {
                pattern = ResourceBundle.getBundle(base, bundleLocale, Messages.class.getClassLoader(),
                        ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES)).getString(key);
                break;
            } catch (java.util.MissingResourceException next) {
                // paquet suivant
            }
        }
        if (pattern == null) {
            return key;
        }
        return args == null || args.length == 0 ? pattern : new MessageFormat(pattern, current).format(args);
    }
}
