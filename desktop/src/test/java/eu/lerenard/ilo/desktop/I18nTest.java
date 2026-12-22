package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.After;
import org.junit.Test;

public class I18nTest {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\d+}");

    @After
    public void restore() { I18n.setLocale(Locale.FRENCH); }

    @Test
    public void dictionaryEntriesAreUniqueAndKeepPlaceholders() throws Exception {
        Set<String> seen = new HashSet<>();
        try (InputStream in = I18n.class.getResourceAsStream("i18n/fr_en.txt");
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("#") || line.isEmpty()) continue;
                String[] parts = line.split("\t", 2);
                assertEquals("ligne sans tabulation : " + line, 2, parts.length);
                assertTrue("doublon : " + parts[0], seen.add(parts[0]));
                assertEquals("espaces réservés différents : " + line, placeholders(parts[0]), placeholders(parts[1]));
                assertTrue("traduction vide : " + line, !parts[1].trim().isEmpty());
            }
        }
        assertTrue(seen.size() > 100);
    }

    @Test
    public void frenchKeepsSourceTextAndEnglishTranslates() {
        I18n.setLocale(Locale.FRENCH);
        assertEquals("Annuler", I18n.f("Annuler"));
        assertEquals("Console — A (h)", I18n.f("Console — {0} ({1})", "A", "h"));
        I18n.setLocale(Locale.ENGLISH);
        assertEquals("Cancel", I18n.f("Annuler"));
        assertEquals("Cannot save: disque plein", I18n.f("Enregistrement impossible : {0}", "disque plein"));
    }

    @Test
    public void englishChoiceWinsOverFrenchSystemLanguage() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.FRENCH);
            I18n.setLocale(Locale.ENGLISH);
            assertEquals("Quit", I18n.t("app.quit"));
            I18n.setLocale(Locale.FRENCH);
            assertEquals("Quitter", I18n.t("app.quit"));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    public void formattedMessagesDoubleTheirApostrophes() throws Exception {
        // MessageFormat supprime une apostrophe simple : « l'ouverture » deviendrait « louverture ».
        String[] bundles = {"app", "console", "lo100", "fleet", "dialogs", "panels_a", "panels_b"};
        for (String bundle : bundles) {
            for (String suffix : new String[] {"", "_fr"}) {
                java.util.Properties p = new java.util.Properties();
                String name = "i18n/" + bundle + suffix + ".properties";
                try (InputStream in = I18n.class.getResourceAsStream(name)) {
                    if (in == null) {
                        continue;
                    }
                    p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
                }
                for (String key : p.stringPropertyNames()) {
                    String value = p.getProperty(key);
                    if (PLACEHOLDER.matcher(value).find()) {
                        assertTrue(name + " " + key + " : apostrophe simple dans un message formaté",
                                !value.replace("''", "").contains("'"));
                    }
                }
            }
        }
    }

    private static Set<String> placeholders(String s) {
        Set<String> out = new HashSet<>();
        Matcher m = PLACEHOLDER.matcher(s);
        while (m.find()) out.add(m.group());
        return out;
    }
}
