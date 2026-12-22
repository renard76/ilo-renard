package eu.lerenard.ilo.desktop;

import java.io.InputStream;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;
import static org.junit.Assert.*;

public class AppBundleConsistencyTest {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\d+)(?:,[^}]*)?}");

    @Test public void appBundlesHaveMatchingKeysAndPlaceholders() throws Exception {
        for (String bundle : new String[] {"app", "console", "lo100", "fleet"}) {
            Properties en = load(bundle + ".properties"), fr = load(bundle + "_fr.properties");
            assertEquals(bundle + ": French keys missing in English", en.stringPropertyNames(), fr.stringPropertyNames());
            for (String key : en.stringPropertyNames()) assertEquals(bundle + ": placeholder mismatch: " + key,
                    placeholders(en.getProperty(key)), placeholders(fr.getProperty(key)));
        }
    }

    private static Properties load(String name) throws Exception {
        Properties p = new Properties();
        try (InputStream in = AppBundleConsistencyTest.class.getResourceAsStream("/eu/lerenard/ilo/desktop/i18n/" + name)) {
            assertNotNull(name, in); p.load(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
        }
        return p;
    }

    private static String placeholders(String text) {
        java.util.List<String> values = new java.util.ArrayList<>(); Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) values.add(m.group(1)); java.util.Collections.sort(values); return values.toString();
    }
}
