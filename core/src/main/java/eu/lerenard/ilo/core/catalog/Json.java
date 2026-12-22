package eu.lerenard.ilo.core.catalog;

import eu.lerenard.ilo.core.Generation;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Accès typé et strict aux structures produites par {@link MiniJson}. */
final class Json {
    private Json() {
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> obj(Object o, String where) {
        if (!(o instanceof Map)) {
            throw new IllegalArgumentException(where + " : objet attendu");
        }
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Object o, String where) {
        if (!(o instanceof List)) {
            throw new IllegalArgumentException(where + " : tableau attendu");
        }
        return (List<Object>) o;
    }

    static String str(Map<String, Object> m, String key, String where, boolean required) {
        Object v = m.get(key);
        if (v == null) {
            if (required) {
                throw new IllegalArgumentException(where + " : champ \"" + key + "\" manquant");
            }
            return null;
        }
        if (!(v instanceof String) || ((String) v).isEmpty()) {
            throw new IllegalArgumentException(where + " : \"" + key + "\" doit être une chaîne non vide");
        }
        return (String) v;
    }

    static String optStr(Map<String, Object> m, String key, String where) {
        return str(m, key, where, false);
    }

    static boolean bool(Map<String, Object> m, String key, String where) {
        Object v = m.get(key);
        if (v == null) {
            return false;
        }
        if (!(v instanceof Boolean)) {
            throw new IllegalArgumentException(where + " : \"" + key + "\" doit être booléen");
        }
        return (Boolean) v;
    }

    static List<String> strList(Map<String, Object> m, String key, String where) {
        Object v = m.get(key);
        List<String> out = new ArrayList<>();
        if (v == null) {
            return out;
        }
        for (Object o : list(v, where + "/" + key)) {
            if (!(o instanceof String) || ((String) o).isEmpty()) {
                throw new IllegalArgumentException(where + " : \"" + key + "\" ne contient que des chaînes non vides");
            }
            out.add((String) o);
        }
        return out;
    }

    static Set<Generation> generations(Object v, String where) {
        EnumSet<Generation> set = EnumSet.noneOf(Generation.class);
        for (Object o : list(v, where + "/generations")) {
            if (!(o instanceof String)) {
                throw new IllegalArgumentException(where + " : génération invalide");
            }
            try {
                set.add(Generation.valueOf((String) o));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(where + " : génération inconnue \"" + o + "\"");
            }
        }
        if (set.isEmpty()) {
            throw new IllegalArgumentException(where + " : generations vide");
        }
        return set;
    }

    /**
     * Développe les entrées portant {@code "repeat": N} : le nom (et le titre) contiennent {@code {n}},
     * remplacé par 1..N.
     */
    static List<Object> expandRepeat(List<Object> in, String where) {
        List<Object> out = new ArrayList<>();
        for (Object o : in) {
            Map<String, Object> m = obj(o, where);
            Object rep = m.get("repeat");
            if (rep == null) {
                out.add(m);
                continue;
            }
            if (!(rep instanceof Long) || (Long) rep < 1 || (Long) rep > 64) {
                throw new IllegalArgumentException(where + " : repeat doit être un entier de 1 à 64");
            }
            String name = str(m, "name", where, true);
            if (!name.contains("{n}")) {
                throw new IllegalArgumentException(where + "/" + name + " : repeat exige {n} dans name");
            }
            for (long n = 1; n <= (Long) rep; n++) {
                Map<String, Object> c = new LinkedHashMap<>(m);
                c.remove("repeat");
                c.put("name", name.replace("{n}", Long.toString(n)));
                Object t = c.get("title_fr");
                if (t instanceof String) {
                    c.put("title_fr", ((String) t).replace("{n}", Long.toString(n)));
                }
                out.add(c);
            }
        }
        return out;
    }
}
