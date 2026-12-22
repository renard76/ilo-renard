package eu.lerenard.ilo.core.catalog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.List;
import java.util.Map;
import org.junit.Test;

public class MiniJsonTest {

    @SuppressWarnings("unchecked")
    @Test
    public void parsesNestedDocument() {
        Object o = MiniJson.parse("{\"a\": [1, -2, 3.5, 1e2, true, false, null, \"x\"], \"b\": {\"c\": {}}, \"d\": []}");
        Map<String, Object> m = (Map<String, Object>) o;
        List<Object> a = (List<Object>) m.get("a");
        assertEquals(Long.valueOf(1), a.get(0));
        assertEquals(Long.valueOf(-2), a.get(1));
        assertEquals(Double.valueOf(3.5), a.get(2));
        assertEquals(Double.valueOf(100), a.get(3));
        assertEquals(Boolean.TRUE, a.get(4));
        assertEquals(Boolean.FALSE, a.get(5));
        assertNull(a.get(6));
        assertEquals("x", a.get(7));
        assertTrue(((Map<?, ?>) ((Map<?, ?>) m.get("b")).get("c")).isEmpty());
        assertTrue(((List<?>) m.get("d")).isEmpty());
    }

    @Test
    public void keepsKeyOrder() {
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) MiniJson.parse("{\"z\":1,\"a\":2,\"m\":3}");
        assertEquals("[z, a, m]", m.keySet().toString());
    }

    @Test
    public void decodesEscapesAndUnicode() {
        assertEquals("a\"b\\c/d\n\t\u00e9\u20ac", MiniJson.parse("\"a\\\"b\\\\c\\/d\\n\\t\\u00e9\\u20AC\""));
        assertEquals("é « »", MiniJson.parse("\"é « »\""));
    }

    @Test
    public void rejectsMalformedDocuments() {
        String[] bad = {
            "", "{", "[1,]", "{\"a\":1,}", "{\"a\" 1}", "{a:1}", "\"abc", "\"\\x\"", "\"\\u12\"", "01", "1.", "-",
            "tru", "{} x", "[1 2]", "{\"a\":1,\"a\":2}", "\"a\nb\"", "1e",
        };
        for (String s : bad) {
            try {
                MiniJson.parse(s);
                fail("devait échouer : " + s);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().startsWith("JSON invalide"));
            }
        }
    }

    @Test
    public void errorMessageGivesPosition() {
        try {
            MiniJson.parse("{\n  \"a\": ?\n}");
            fail();
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("ligne 2"));
        }
    }

    @Test
    public void limitsNestingDepth() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            b.append('[');
        }
        try {
            MiniJson.parse(b.toString());
            fail();
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("profonde"));
        }
    }
}
