package eu.lerenard.ilo.desktop;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;

/**
 * Textes de l'interface du bureau. Les textes vivent dans {@code i18n/app*.properties} et
 * {@code i18n/console*.properties} (anglais par défaut, {@code _fr} pour le français). La langue suit le système,
 * sauf réglage de l'utilisateur ({@link #setLocale}).
 */
public final class I18n {
    private static final String[] BUNDLES = {"eu.lerenard.ilo.desktop.i18n.app", "eu.lerenard.ilo.desktop.i18n.console",
        "eu.lerenard.ilo.desktop.i18n.lo100", "eu.lerenard.ilo.desktop.i18n.fleet",
        "eu.lerenard.ilo.desktop.i18n.dialogs", "eu.lerenard.ilo.desktop.i18n.panels_a", "eu.lerenard.ilo.desktop.i18n.panels_b"};
    private static volatile Locale locale = Locale.getDefault();

    private I18n() {
    }

    public static Locale locale() {
        return locale;
    }

    /** Change la langue de l'interface (les fenêtres déjà ouvertes gardent leurs textes). */
    public static void setLocale(Locale newLocale) {
        locale = newLocale == null ? Locale.getDefault() : newLocale;
        eu.lerenard.ilo.core.i18n.Messages.setLocale(locale);
    }

    /** Texte traduit ; {@code args} remplacent {0}, {1}… (syntaxe {@link MessageFormat}). Clé inconnue : la clé elle-même. */
    public static String t(String key, Object... args) {
        String pattern = null;
        for (String base : BUNDLES) {
            try {
                pattern = ResourceBundle.getBundle(base, locale,
                        ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES)).getString(key);
                break;
            } catch (MissingResourceException next) {
                // essai du paquet suivant
            }
        }
        if (pattern == null) {
            return key;
        }
        return args.length == 0 ? pattern : new MessageFormat(pattern, locale).format(args);
    }

    private static volatile Map<String, String> dictionary;

    /**
     * Texte écrit en français dans le code : affiché tel quel en français, traduit en anglais par le dictionnaire
     * {@code i18n/fr_en.txt} sinon (repli sur le français si le texte n'y figure pas). {@code {0}}, {@code {1}}…
     * sont remplacés par les arguments (remplacement simple : les apostrophes n'ont pas de sens particulier).
     */
    public static String f(String french, Object... args) {
        String text = french;
        if (!"fr".equals(locale.getLanguage())) {
            String english = dictionary().get(french);
            if (english != null) {
                text = english;
            }
        }
        for (int i = 0; i < args.length; i++) {
            text = text.replace("{" + i + "}", String.valueOf(args[i]));
        }
        return text;
    }

    private static Map<String, String> dictionary() {
        Map<String, String> d = dictionary;
        if (d == null) {
            d = new HashMap<>();
            try (InputStream in = I18n.class.getResourceAsStream("i18n/fr_en.txt")) {
                if (in != null) {
                    BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                    for (String line = r.readLine(); line != null; line = r.readLine()) {
                        int tab = line.indexOf('\t');
                        if (tab > 0 && !line.startsWith("#")) {
                            d.put(unescape(line.substring(0, tab)), unescape(line.substring(tab + 1)));
                        }
                    }
                }
            } catch (IOException unreadable) {
                // dictionnaire absent : les textes restent en français
            }
            dictionary = d;
        }
        return d;
    }

    private static String unescape(String s) {
        return s.replace("\\n", "\n").replace("\\t", "\t").replace("\\\\", "\\");
    }
}
