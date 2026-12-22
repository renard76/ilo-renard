package eu.lerenard.ilo.core.i18n;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.After;
import org.junit.Test;

public class MessagesTest {
    private static final Pattern ARG = Pattern.compile("\\{(\\d+)(?:,[^}]*)?}");
    private static final String BASE = "/eu/lerenard/ilo/core/i18n/messages";

    private static Properties load(String suffix) throws IOException {
        Properties p = new Properties();
        try (InputStream in = MessagesTest.class.getResourceAsStream(BASE + suffix + ".properties")) {
            if (in == null) throw new IOException("Missing bundle " + suffix);
            p.load(in);
        }
        return p;
    }

    @After public void restoreLocale() { Messages.setLocale(Locale.getDefault()); }

    @Test public void bundlesHaveSameKeysAndArguments() throws IOException {
        Properties en = load(""), fr = load("_fr");
        assertEquals(en.stringPropertyNames(), fr.stringPropertyNames());
        for (String key : en.stringPropertyNames()) {
            assertEquals(key, placeholders(en.getProperty(key)), placeholders(fr.getProperty(key)));
        }
    }

    @Test public void localeChangesVisibleMessages() {
        Messages.setLocale(Locale.ENGLISH);
        String english = Messages.t("core.vmedia.ilo2.error.33");
        Messages.setLocale(Locale.FRENCH);
        String french = Messages.t("core.vmedia.ilo2.error.33");
        assertNotEquals(english, french);
        assertTrue(french.contains("lecteur virtuel"));
    }

    private static String placeholders(String text) {
        Matcher m = ARG.matcher(text);
        StringBuilder b = new StringBuilder();
        while (m.find()) b.append(m.group(1)).append(',');
        return b.toString();
    }
}
