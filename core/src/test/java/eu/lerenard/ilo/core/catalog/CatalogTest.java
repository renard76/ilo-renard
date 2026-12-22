package eu.lerenard.ilo.core.catalog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.catalog.CatalogCommand.Danger;
import eu.lerenard.ilo.core.model.Fixtures;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

public class CatalogTest {
    private static final Catalog CATALOG = Catalog.load();

    private static Map<String, String> v(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    public void keysAreUniqueAndEveryCommandIsComplete() {
        Set<String> seen = new HashSet<>();
        for (CatalogCommand c : CATALOG.commands()) {
            assertTrue("clé dupliquée " + c.key(), seen.add(c.key()));
            assertFalse(c.titleFr().isEmpty());
            assertFalse(c.generations().isEmpty());
            assertEquals(c.isWrite(), !c.mode().equals("read"));
            assertTrue(c.block().endsWith("_INFO"));
            assertTrue(c.name().equals(c.name().toUpperCase(Locale.ROOT)) || c.name().equals("value"));
        }
        assertTrue("toutes les lectures des guides et les options d'écriture", CATALOG.commands().size() >= 55);
        assertEquals(Arrays.asList("USER_INFO", "RIB_INFO", "DIR_INFO", "RACK_INFO", "BLADESYSTEM_INFO", "SERVER_INFO",
                "SSO_INFO"), Arrays.asList(CATALOG.blocks().toArray()));
    }

    @Test
    public void dangerMatchesWhatTheCommandDoes() {
        String[] destructive = {"SET_HOST_POWER", "PRESS_PWR_BTN", "HOLD_PWR_BTN", "COLD_BOOT_SERVER", "WARM_BOOT_SERVER",
            "RESET_SERVER"};
        Set<String> destr = new HashSet<>(Arrays.asList(destructive));
        for (CatalogCommand c : CATALOG.commands()) {
            if (destr.contains(c.name())) {
                assertEquals(c.key(), Danger.DESTRUCTIVE, c.danger());
            } else if (c.isWrite()) {
                assertEquals(c.key(), Danger.CONFIRM, c.danger());
            } else {
                assertEquals(c.key(), Danger.NONE, c.danger());
            }
        }
        for (String n : destructive) {
            boolean found = false;
            for (CatalogCommand c : CATALOG.commands()) {
                found |= c.name().equals(n);
            }
            assertTrue("commande dangereuse absente : " + n, found);
        }
    }

    @Test
    public void generationsFollowTheMeasurementsOnTheTestServers() {
        assertEquals(Generation.ILO3, only("SERVER_INFO", "GET_PRODUCT_NAME", "read"));
        assertNull(CATALOG.find("RIB_INFO", "GET_PRODUCT_NAME", "read"));
        assertEquals(Generation.ILO2, only("RIB_INFO", "GET_TWOFACTOR_SETTINGS", "read"));
        assertEquals(Generation.ILO2, only("RIB_INFO", "GET_CERT_SUBJECT_INFO", "read"));
        for (String n : new String[] {"GET_ALL_LICENSES", "GET_ALL_LANGUAGES", "GET_LANGUAGE", "GET_HOTKEY_CONFIG",
            "GET_SECURITY_MSG", "GET_FIPS_STATUS"}) {
            assertEquals(n, Generation.ILO3, only("RIB_INFO", n, "read"));
        }
        for (String n : new String[] {"GET_SERVER_NAME", "GET_HOST_POWER_STATUS", "GET_EMBEDDED_HEALTH", "GET_PWREG"}) {
            CatalogCommand c = CATALOG.find("SERVER_INFO", n, "read");
            assertTrue(n, c.supports(Generation.ILO2) && c.supports(Generation.ILO3));
        }
    }

    private static Generation only(String block, String name, String mode) {
        CatalogCommand c = CATALOG.find(block, name, mode);
        assertNotNull(block + "/" + name, c);
        assertEquals(1, c.generations().size());
        return c.generations().iterator().next();
    }

    @Test
    public void forGenerationFiltersCommands() {
        for (Generation g : Generation.values()) {
            for (CatalogCommand c : CATALOG.forGeneration(g)) {
                assertTrue(c.supports(g));
            }
        }
        assertNotNull(find(CATALOG.forGeneration(Generation.ILO3), "GET_PRODUCT_NAME"));
        assertNull(find(CATALOG.forGeneration(Generation.ILO2), "GET_PRODUCT_NAME"));
        assertNotNull(find(CATALOG.forGeneration(Generation.ILO2), "GET_TWOFACTOR_SETTINGS"));
        assertNull(find(CATALOG.forGeneration(Generation.ILO3), "GET_TWOFACTOR_SETTINGS"));
    }

    private static CatalogCommand find(java.util.List<CatalogCommand> l, String name) {
        for (CatalogCommand c : l) {
            if (c.name().equals(name)) {
                return c;
            }
        }
        return null;
    }

    /** Chaque lecture déclarée « verified » a sa réponse réelle enregistrée, avec un statut nul. */
    @Test
    public void everyVerifiedReadHasARealSuccessfulFixture() throws Exception {
        int checked = 0;
        for (CatalogCommand c : CATALOG.commands()) {
            for (Generation g : c.verified()) {
                String dir = g == Generation.ILO2 ? "ilo2" : "ilo3";
                String name = fixtureName(c);
                assertTrue("fixture manquante " + dir + "/" + name + " pour " + c.key(), Fixtures.exists(dir, name));
                RibclResult r = Fixtures.load(dir, name);
                assertTrue(dir + "/" + name + " devrait être un succès", r.ok());
                checked++;
            }
        }
        assertTrue(checked >= 50);
    }

    private static String fixtureName(CatalogCommand c) {
        if (c.name().equals("GET_EVENT_LOG")) {
            return c.block().equals("SERVER_INFO") ? "get_event_log_iml" : "get_event_log_ilo";
        }
        return c.name().toLowerCase(Locale.ROOT);
    }

    // ---- Schéma ----

    private static String doc(String command) {
        return "{\"commands\": [" + command + "]}";
    }

    private static final String GOOD = "{\"block\":\"X_INFO\",\"mode\":\"read\",\"name\":\"GET_X\",\"title_fr\":\"t\","
            + "\"generations\":[\"ILO2\"],\"danger\":\"none\"}";

    @Test
    public void schemaAcceptsAMinimalCommand() {
        Catalog c = Catalog.parse(doc(GOOD));
        assertEquals(1, c.commands().size());
        assertNotNull(c.find("X_INFO", "GET_X", "read"));
        assertNull(c.find("X_INFO", "GET_X", "write"));
    }

    @Test
    public void schemaRejectsInvalidCommands() {
        rejects(doc(GOOD + "," + GOOD), "dupliquée");
        rejects(doc(GOOD.replace("\"none\"", "\"confirm\"")), "lecture");
        rejects(doc(GOOD.replace("\"read\"", "\"write\"")), "écriture");
        rejects(doc(GOOD.replace("\"read\"", "\"append\"")), "mode");
        rejects(doc(GOOD.replace("\"ILO2\"", "\"ILO9\"")), "génération");
        rejects(doc(GOOD.replace("[\"ILO2\"]", "[]")), "vide");
        rejects(doc(GOOD.replace("\"danger\":\"none\"", "\"danger\":\"huge\"")), "danger");
        rejects(doc(GOOD.replace("\"title_fr\":\"t\",", "")), "title_fr");
        rejects(doc(GOOD.replace("}", ",\"surprise\":1}")), "inconnu");
        rejects(doc(GOOD.replace("}", ",\"verified\":[\"ILO3\"]}")), "hors de generations");
        rejects(doc(GOOD.replace("}", ",\"attributes\":[{\"name\":\"A\",\"type\":\"enum\"}]}")), "enum sans values");
        rejects(doc(GOOD.replace("}", ",\"attributes\":[{\"name\":\"A\",\"type\":\"text\",\"values\":[\"x\"]}]}")),
                "réservé au type enum");
        rejects(doc(GOOD.replace("}", ",\"attributes\":[{\"name\":\"A\",\"type\":\"blob\"}]}")), "BLOB");
        rejects(doc(GOOD.replace("}", ",\"attributes\":[{\"name\":\"A\",\"type\":\"text\"}],"
                + "\"children\":[{\"name\":\"A\",\"type\":\"text\"}]}")), "à la fois attribut et enfant");
        rejects(doc(GOOD.replace("}", ",\"children\":[{\"name\":\"A\",\"type\":\"text\"},{\"name\":\"A\",\"type\":\"text\"}]}")),
                "dupliqué");
        rejects("{\"commands\": {}}", "tableau");
        rejects("[]", "objet");
    }

    private static void rejects(String json, String fragment) {
        try {
            Catalog.parse(json);
            fail("devait être refusé : " + fragment);
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage() + " devrait contenir " + fragment, e.getMessage().contains(fragment));
        }
    }

    @Test
    public void repeatExpandsNumberedChildren() {
        Catalog c = Catalog.parse(doc("{\"block\":\"X_INFO\",\"mode\":\"write\",\"name\":\"MOD_X\",\"title_fr\":\"t\","
                + "\"generations\":[\"ILO2\"],\"danger\":\"confirm\",\"children\":["
                + "{\"name\":\"CTX_{n}\",\"repeat\":3,\"type\":\"text\",\"title_fr\":\"Contexte {n}\"}]}"));
        CatalogCommand m = c.find("X_INFO", "MOD_X", "write");
        assertEquals(3, m.children().size());
        assertEquals("CTX_1", m.children().get(0).name());
        assertEquals("CTX_3", m.children().get(2).name());
        assertEquals("Contexte 2", m.children().get(1).titleFr());
        rejects(doc("{\"block\":\"X_INFO\",\"mode\":\"write\",\"name\":\"MOD_X\",\"title_fr\":\"t\","
                + "\"generations\":[\"ILO2\"],\"danger\":\"confirm\",\"children\":[{\"name\":\"CTX\",\"repeat\":3,\"type\":\"text\"}]}"),
                "{n}");
    }

    // ---- Construction du XML ----

    @Test
    public void buildsPowerCommandWithValidatedEnum() {
        CatalogCommand c = CATALOG.find("SERVER_INFO", "SET_HOST_POWER", "write");
        assertEquals("<SERVER_INFO MODE=\"write\"><SET_HOST_POWER HOST_POWER=\"No\"/></SERVER_INFO>",
                c.buildBlock(v("HOST_POWER", "no")));
        try {
            c.buildBlock(v("HOST_POWER", "Maybe"));
            fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("HOST_POWER"));
        }
        try {
            c.buildBlock(v());
            fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("obligatoire"));
        }
    }

    @Test
    public void attributesAreEscaped() {
        Catalog c = Catalog.parse(doc("{\"block\":\"X_INFO\",\"mode\":\"write\",\"name\":\"MOD_X\",\"title_fr\":\"t\","
                + "\"generations\":[\"ILO2\"],\"danger\":\"confirm\",\"attributes\":[{\"name\":\"A\",\"type\":\"text\"}]}"));
        assertEquals("<X_INFO MODE=\"write\"><MOD_X A=\"&lt;&amp;&gt;&quot;&apos;\"/></X_INFO>",
                c.find("X_INFO", "MOD_X", "write").buildBlock(v("A", "<&>\"'")));
    }

    @Test
    public void readCommandWithOptionalAttribute() {
        CatalogCommand c = CATALOG.find("RIB_INFO", "GET_VM_STATUS", "read");
        assertEquals("<RIB_INFO MODE=\"read\"><GET_VM_STATUS DEVICE=\"CDROM\"/></RIB_INFO>", c.buildBlock(v("DEVICE", "cdrom")));
        assertEquals("<RIB_INFO MODE=\"read\"><GET_VM_STATUS/></RIB_INFO>", c.buildBlock(v()));
        assertEquals("<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>",
                CATALOG.find("SERVER_INFO", "GET_HOST_POWER_STATUS", "read").buildBlock(v()));
    }

    @Test
    public void virtualMediaByUrlBuildsMountAndEject() {
        CatalogCommand mount = CATALOG.find("RIB_INFO", "INSERT_VIRTUAL_MEDIA", "write");
        assertEquals("<RIB_INFO MODE=\"write\"><INSERT_VIRTUAL_MEDIA DEVICE=\"CDROM\" IMAGE_URL=\"http://h/a.iso?x=1&amp;y=&quot;2&quot;\"/></RIB_INFO>",
                mount.buildBlock(v("DEVICE", "cdrom", "IMAGE_URL", "http://h/a.iso?x=1&y=\"2\"")));
        CatalogCommand eject = CATALOG.find("RIB_INFO", "EJECT_VIRTUAL_MEDIA", "write");
        assertEquals("<RIB_INFO MODE=\"write\"><EJECT_VIRTUAL_MEDIA DEVICE=\"FLOPPY\"/></RIB_INFO>",
                eject.buildBlock(v("DEVICE", "FLOPPY")));
        CatalogCommand st = CATALOG.find("RIB_INFO", "SET_VM_STATUS", "write");
        assertEquals("<RIB_INFO MODE=\"write\"><SET_VM_STATUS DEVICE=\"CDROM\"><VM_BOOT_OPTION value=\"BOOT_ONCE\"/>"
                + "<VM_WRITE_PROTECT value=\"Y\"/></SET_VM_STATUS></RIB_INFO>",
                st.buildBlock(v("DEVICE", "CDROM", "VM_BOOT_OPTION", "boot_once", "VM_WRITE_PROTECT", "Y")));
    }

    @Test
    public void persistentBootWritesOrderedDeviceElements() {
        CatalogCommand c = CATALOG.find("SERVER_INFO", "SET_PERSISTENT_BOOT", "write");
        assertEquals("<SERVER_INFO MODE=\"write\"><SET_PERSISTENT_BOOT><DEVICE value=\"CDROM\"/><DEVICE value=\"HDD\"/>"
                + "</SET_PERSISTENT_BOOT></SERVER_INFO>", c.buildBlock(v("DEVICE_1", "cdrom", "DEVICE_2", "HDD")));
    }

    @Test
    public void powerRegulatorGroupsWriteOneElementWithAttributes() {
        CatalogCommand c = CATALOG.find("SERVER_INFO", "SET_PWREG", "write");
        assertEquals("<SERVER_INFO MODE=\"write\"><SET_PWREG><PWRALERT TYPE=\"PEAK\"/>"
                + "<PWRALERT_SETTINGS THRESHOLD=\"200\" DURATION=\"35\"/></SET_PWREG></SERVER_INFO>",
                c.buildBlock(v("PWRALERT.TYPE", "peak", "PWRALERT_SETTINGS.THRESHOLD", "200",
                        "PWRALERT_SETTINGS.DURATION", "35")));
        assertEquals("<SERVER_INFO MODE=\"write\"><SET_PWREG><PWRALERT_SETTINGS DURATION=\"35\"/></SET_PWREG></SERVER_INFO>",
                c.buildBlock(v("PWRALERT_SETTINGS.DURATION", "35")));
        assertEquals("<SERVER_INFO MODE=\"write\"><SET_PWREG/></SERVER_INFO>", c.buildBlock(v()));
    }

    @Test
    public void integerFieldsAreValidated() {
        CatalogCommand c = CATALOG.find("SERVER_INFO", "SET_POWER_CAP", "write");
        assertEquals("<SERVER_INFO MODE=\"write\"><SET_POWER_CAP POWER_CAP=\"300\"/></SERVER_INFO>", c.buildBlock(v("POWER_CAP", "300")));
        try {
            c.buildBlock(v("POWER_CAP", "lots"));
            fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("entier"));
        }
    }

    @Test
    public void secretFlagIsParsed() {
        Catalog c = Catalog.parse(doc("{\"block\":\"X_INFO\",\"mode\":\"write\",\"name\":\"MOD_X\",\"title_fr\":\"t\","
                + "\"generations\":[\"ILO2\"],\"danger\":\"confirm\",\"attributes\":["
                + "{\"name\":\"PW\",\"type\":\"text\",\"secret\":true},{\"name\":\"U\",\"type\":\"text\"}]}"));
        java.util.List<CatalogAttribute> a = c.find("X_INFO", "MOD_X", "write").attributes();
        assertTrue(a.get(0).secret());
        assertFalse(a.get(1).secret());
    }

    @Test
    public void administrationIsOutOfScope() {
        String[] excluded = {"ADD_USER", "MOD_USER", "DELETE_USER", "DELETE_CURRENT_USER", "RESET_RIB", "FACTORY_DEFAULTS",
            "UPDATE_RIB_FIRMWARE", "MOD_NETWORK_SETTINGS", "MOD_GLOBAL_SETTINGS", "MOD_SNMP_IM_SETTINGS", "CLEAR_EVENTLOG",
            "MOD_DIR_CONFIG", "MOD_SSO_SETTINGS", "SSO_SERVER", "DELETE_SERVER", "CERTIFICATE_SIGNING_REQUEST",
            "IMPORT_CERTIFICATE", "IMPORT_SSH_KEY", "MOD_TWOFACTOR_SETTINGS", "SET_SECURITY_MSG", "FIPS_ENABLE", "LICENSE",
            "HOTKEY_CONFIG", "COMPUTER_LOCK_CONFIG", "SET_LANGUAGE", "SERVER_NAME", "SET_ASSET_TAG",
            "MOD_DIAGPORT_SETTINGS", "MOD_ENCLOSURE_IP_SETTINGS"};
        Set<String> ex = new HashSet<>(Arrays.asList(excluded));
        for (CatalogCommand c : CATALOG.commands()) {
            assertFalse(c.key(), ex.contains(c.name()));
        }
    }
}
