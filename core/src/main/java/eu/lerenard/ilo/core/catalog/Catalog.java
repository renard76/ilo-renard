package eu.lerenard.ilo.core.catalog;

import eu.lerenard.ilo.core.Generation;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Catalogue des commandes RIBCL ({@code ribcl-catalog.json}, ressource du classpath). Immuable ; la
 * clé d'unicité d'une commande est ({@code block}, {@code name}, {@code mode}).
 */
public final class Catalog {
    public static final String RESOURCE = "/ribcl-catalog.json";

    private static volatile Catalog cached;

    private final List<CatalogCommand> commands;
    private final Map<String, CatalogCommand> byKey;
    private final Set<String> blocks;

    private Catalog(List<CatalogCommand> commands) {
        this.commands = Collections.unmodifiableList(commands);
        Map<String, CatalogCommand> m = new LinkedHashMap<>();
        Set<String> b = new LinkedHashSet<>();
        for (CatalogCommand c : commands) {
            if (m.put(c.key(), c) != null) {
                throw new IllegalArgumentException("Commande dupliquée : " + c.key());
            }
            b.add(c.block());
        }
        this.byKey = m;
        this.blocks = Collections.unmodifiableSet(b);
    }

    /** Charge le catalogue embarqué (une seule fois). */
    public static Catalog load() {
        Catalog c = cached;
        if (c == null) {
            synchronized (Catalog.class) {
                c = cached;
                if (c == null) {
                    try (InputStream in = Catalog.class.getResourceAsStream(RESOURCE)) {
                        if (in == null) {
                            throw new IllegalStateException("Ressource introuvable : " + RESOURCE);
                        }
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) >= 0) {
                            out.write(buf, 0, n);
                        }
                        c = parse(new String(out.toByteArray(), StandardCharsets.UTF_8));
                    } catch (IOException e) {
                        throw new IllegalStateException("Lecture du catalogue impossible", e);
                    }
                    cached = c;
                }
            }
        }
        return c;
    }

    /** Analyse un document de catalogue (visible pour les tests). */
    public static Catalog parse(String json) {
        Map<String, Object> root = Json.obj(MiniJson.parse(json), "catalogue");
        List<CatalogCommand> out = new ArrayList<>();
        List<Object> list = Json.list(root.get("commands"), "commands");
        for (int i = 0; i < list.size(); i++) {
            out.add(CatalogCommand.fromJson(Json.obj(list.get(i), "commands[" + i + "]"), i));
        }
        return new Catalog(out);
    }

    /** Toutes les commandes, dans l'ordre du fichier. */
    public List<CatalogCommand> commands() {
        return commands;
    }

    /** Commande de clé donnée, ou {@code null}. */
    public CatalogCommand find(String block, String name, String mode) {
        return byKey.get(block + "/" + name + "/" + mode);
    }

    /** Commandes existant sur cette génération (un serveur ne montre que celles-ci). */
    public List<CatalogCommand> forGeneration(Generation g) {
        List<CatalogCommand> out = new ArrayList<>();
        for (CatalogCommand c : commands) {
            if (c.supports(g)) {
                out.add(c);
            }
        }
        return out;
    }

    /** Blocs ({@code SERVER_INFO}, {@code RIB_INFO}, …) dans l'ordre de première apparition. */
    public Set<String> blocks() {
        return blocks;
    }
}
