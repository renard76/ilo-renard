package eu.lerenard.ilo.core.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Un test par analyseur, sur les réponses réelles des deux générations. */
public class ParsersTest {

    private static RibclResult ok(String body) throws Exception {
        return RibclResult.parse("<RIBCL VERSION=\"2.22\"><RESPONSE STATUS=\"0x0000\" MESSAGE=\"No error\"/>"
                + body + "</RIBCL>");
    }

    // ---- PowerState ----

    @Test
    public void powerState() throws Exception {
        assertTrue(PowerState.parse(Fixtures.load("ilo2", "get_host_power_status")).isKnown());
        PowerState off = PowerState.parse(ok("<GET_HOST_POWER HOST_POWER=\"OFF\"/>"));
        assertTrue(off.isOff());
        assertFalse(off.isOn());
        PowerState on = PowerState.parse(ok("<GET_HOST_POWER HOST_POWER=\"ON\"/>"));
        assertTrue(on.isOn());
        PowerState odd = PowerState.parse(ok("<GET_HOST_POWER HOST_POWER=\"Resetting\"/>"));
        assertFalse(odd.isKnown());
        assertFalse(odd.isOn());
        assertFalse(odd.isOff());
        // Les deux générations répondent dans la même forme.
        assertEquals("ON", PowerState.parse(Fixtures.load("ilo3", "get_host_power_status")).raw());
    }

    // ---- LogEntry ----

    @Test
    public void imlLogIlo3() throws Exception {
        LogEntry.Log log = LogEntry.parse(Fixtures.load("ilo3", "get_event_log_iml"));
        assertEquals("Integrated Management Log", log.title());
        assertEquals(12, log.entries().size());
        LogEntry e = log.entries().get(0);
        assertEquals(LogEntry.Severity.CAUTION, e.severity());
        assertEquals("POST Message", e.eventClass());
        assertEquals(LocalDateTime.of(2023, 12, 29, 22, 25), e.lastUpdate());
        assertEquals(1, e.count());
        assertEquals("POST Error: 1785-Drive Array not Configured", e.description());
    }

    @Test
    public void iloLogIlo2KeepsUnsetClockAsNull() throws Exception {
        LogEntry.Log log = LogEntry.parse(Fixtures.load("ilo2", "get_event_log_ilo"));
        assertEquals("iLO 2 Event Log", log.title());
        assertEquals(40, log.entries().size());
        LogEntry first = log.entries().get(0);
        assertNull(first.lastUpdate());
        assertEquals("Power restored to iLO 2.", first.description());
        // Les entrées sans date passent en fin dans le tri du plus récent au plus ancien.
        List<LogEntry> sorted = log.newestFirst();
        assertEquals(40, sorted.size());
        assertNull(sorted.get(sorted.size() - 1).lastUpdate());
        assertFalse(log.search("restored").isEmpty());
        assertTrue(log.search("zzz-absent-zzz").isEmpty());
        assertFalse(log.bySeverity(LogEntry.Severity.INFORMATIONAL).isEmpty());
    }

    @Test
    public void logTimeParsing() {
        assertEquals(LocalDateTime.of(2025, 11, 21, 20, 16), LogEntry.parseTime("11/21/2025 20:16"));
        assertNull(LogEntry.parseTime("[NOT SET] "));
        assertNull(LogEntry.parseTime(null));
        assertEquals(LogEntry.Severity.UNKNOWN, LogEntry.Severity.of("???"));
        assertEquals(LogEntry.Severity.FAILED, LogEntry.Severity.of("Failed"));
    }

    // ---- NetworkSettings ----

    @Test
    public void networkSettingsIlo2() throws Exception {
        NetworkSettings n = NetworkSettings.parse(Fixtures.load("ilo2", "get_network_settings"));
        assertEquals(Boolean.TRUE, n.nicEnabled());
        assertEquals(Boolean.FALSE, n.sharedNetworkPort());
        // VLAN : <VLAN ENABLED="N"/> chez l'iLO 2.
        assertEquals(Boolean.FALSE, n.vlanEnabled());
        assertEquals(Integer.valueOf(0), n.vlanId());
        assertEquals(Boolean.TRUE, n.dhcpEnabled());
        assertEquals("192.168.1.155", n.ipAddress());
        assertEquals("255.255.255.0", n.subnetMask());
        assertEquals("192.168.1.1", n.gateway());
        assertEquals("8.8.8.8", n.primaryDns());
        assertEquals(3, n.staticRoutes().size());
        assertEquals("0.0.0.0", n.staticRoutes().get(0).destination());
        assertEquals("", n.staticRoutes().get(0).mask());
        assertTrue(n.ipv6Addresses().isEmpty());
        assertNull(n.sntpServer1());
        assertNull(n.timezone());
        assertTrue(n.all().containsKey("GRATUITOUS_ARP"));
    }

    @Test
    public void networkSettingsIlo3() throws Exception {
        NetworkSettings n = NetworkSettings.parse(Fixtures.load("ilo3", "get_network_settings"));
        assertEquals(Boolean.TRUE, n.sharedNetworkPort());
        // VLAN : <VLAN_ENABLED VALUE="N"/> chez l'iLO 3.
        assertEquals(Boolean.FALSE, n.vlanEnabled());
        assertEquals("192.168.1.238", n.ipAddress());
        assertEquals(Boolean.TRUE, n.dhcpSntp());
        assertEquals("Atlantic/Reykjavik", n.timezone());
        assertEquals(3, n.staticRoutes().size());
        assertNotNull(n.staticRoutes().get(0).mask());
    }

    @Test
    public void networkSettingsIpv6AndVlanVariants() throws Exception {
        NetworkSettings n = NetworkSettings.parse(ok("<GET_NETWORK_SETTINGS><VLAN ENABLED=\"Y\"/>"
                + "<IPV6_ADDRESS VALUE=\"fe80::1\" PREFIXLEN=\"64\" ADDR_SOURCE=\"SLAAC\" ADDR_STATUS=\"ACTIVE\"/>"
                + "</GET_NETWORK_SETTINGS>"));
        assertEquals(Boolean.TRUE, n.vlanEnabled());
        assertEquals(1, n.ipv6Addresses().size());
        assertEquals("fe80::1", n.ipv6Addresses().get(0).address());
        assertEquals(64, n.ipv6Addresses().get(0).prefixLength());
        assertEquals("SLAAC", n.ipv6Addresses().get(0).source());
        assertEquals("ACTIVE", n.ipv6Addresses().get(0).status());
    }

    // ---- GlobalSettings ----

    @Test
    public void globalSettings() throws Exception {
        GlobalSettings g2 = GlobalSettings.parse(Fixtures.load("ilo2", "get_global_settings"));
        assertEquals(Integer.valueOf(30), g2.sessionTimeoutMinutes());
        assertEquals(Integer.valueOf(443), g2.httpsPort());
        assertEquals(Integer.valueOf(80), g2.httpPort());
        assertEquals(Integer.valueOf(23), g2.remoteConsolePort());
        assertEquals(Integer.valueOf(17988), g2.virtualMediaPort());
        assertEquals(Boolean.TRUE, g2.sshEnabled());
        assertEquals(Boolean.FALSE, g2.telnetEnabled());
        assertEquals(Integer.valueOf(8), g2.minPasswordLength());
        assertEquals("Enabled-Authentication Required", g2.serialCliStatus());
        assertEquals("Enabled-every 3rd failure", g2.authenticationFailureLogging());

        GlobalSettings g3 = GlobalSettings.parse(Fixtures.load("ilo3", "get_global_settings"));
        assertEquals(Integer.valueOf(17990), g3.remoteConsolePort());
        assertNull(g3.telnetEnabled());
        assertEquals(Integer.valueOf(443), g3.httpsPort());
    }

    // ---- SnmpSettings ----

    @Test
    public void snmpSettings() throws Exception {
        SnmpSettings s2 = SnmpSettings.parse(Fixtures.load("ilo2", "get_snmp_im_settings"));
        assertEquals(Arrays.asList("", "", ""), s2.alertDestinations());
        assertEquals(Boolean.FALSE, s2.ribTraps());
        assertEquals(Boolean.FALSE, s2.osTraps());
        assertEquals(Boolean.TRUE, s2.snmpPassthrough());
        assertEquals("linux", s2.webAgentAddress());
        assertEquals(Integer.valueOf(3), s2.cimSecurityMask());

        SnmpSettings s3 = SnmpSettings.parse(Fixtures.load("ilo3", "get_snmp_im_settings"));
        assertEquals(Boolean.TRUE, s3.ribTraps());
        assertEquals("ml110-G7", s3.webAgentAddress());
    }

    // ---- UserInfo ----

    @Test
    public void usersIlo2() throws Exception {
        List<UserInfo> all = UserInfo.parseAll(Fixtures.load("ilo2", "get_all_user_info"));
        assertEquals(3, all.size());
        assertEquals("Administrator", all.get(0).login());
        assertEquals(Boolean.TRUE, all.get(0).admin());
        assertEquals(Boolean.TRUE, all.get(0).configIlo());
        assertNull(all.get(0).loginPriv());
        assertEquals(Arrays.asList("Administrator", "thib", "renard"),
                UserInfo.parseLogins(Fixtures.load("ilo2", "get_all_users")));
    }

    @Test
    public void usersIlo3() throws Exception {
        assertEquals(2, UserInfo.parseAll(Fixtures.load("ilo3", "get_all_user_info")).size());
        assertEquals(Arrays.asList("Administrator", "thib"),
                UserInfo.parseLogins(Fixtures.load("ilo3", "get_all_users")));
        UserInfo thib = UserInfo.parse(Fixtures.load("ilo3", "get_user"));
        assertEquals("thib", thib.login());
        assertEquals("thib", thib.name());
        assertEquals(Boolean.TRUE, thib.remoteConsole());
        assertEquals(Boolean.TRUE, thib.virtualMedia());
        assertEquals(Boolean.TRUE, UserInfo.parse(Fixtures.load("ilo2", "get_user")).resetServer());
    }

    @Test
    public void userPrivilegesAsElementsAndNo() throws Exception {
        UserInfo u = UserInfo.parse(ok("<GET_USER USER_NAME=\"a\" USER_LOGIN=\"b\" ADMIN_PRIV=\"N\" "
                + "REMOTE_CONS_PRIV=\"Y\"><CONFIG_ILO_PRIV value=\"No\"/></GET_USER>"));
        assertEquals(Boolean.FALSE, u.admin());
        assertEquals(Boolean.TRUE, u.remoteConsole());
        assertEquals(Boolean.FALSE, u.configIlo());
        assertNull(u.resetServer());
    }

    // ---- FirmwareInfo ----

    @Test
    public void firmwareInfo() throws Exception {
        FirmwareInfo f2 = FirmwareInfo.parse(Fixtures.load("ilo2", "get_fw_version"));
        assertEquals("2.33", f2.version());
        assertEquals("Mar 20 2018", f2.date());
        assertEquals("iLO2", f2.managementProcessor());
        assertEquals("iLO 2 Advanced", f2.licenseType());
        assertEquals(Generation.ILO2, f2.generation());

        FirmwareInfo f3 = FirmwareInfo.parse(Fixtures.load("ilo3", "get_fw_version"));
        assertEquals("1.94", f3.version());
        assertEquals("iLO3", f3.managementProcessor());
        assertEquals(Generation.ILO3, f3.generation());
        assertNull(FirmwareInfo.parse(ok("<GET_FW_VERSION FIRMWARE_VERSION=\"2.50\" MANAGEMENT_PROCESSOR=\"iLO4\"/>"))
                .generation());
    }

    // ---- VmStatus ----

    @Test
    public void vmStatus() throws Exception {
        for (String gen : new String[] {"ilo2", "ilo3"}) {
            VmStatus fl = VmStatus.parse(Fixtures.load(gen, "get_vm_status_floppy"));
            assertEquals("FLOPPY", fl.device());
            assertFalse(fl.appletConnected());
            assertEquals("NO_BOOT", fl.bootOption());
            assertFalse(fl.imageInserted());
            assertFalse(fl.writeProtected());
            assertEquals("", fl.imageUrl());
            assertEquals("CDROM", VmStatus.parse(Fixtures.load(gen, "get_vm_status_cdrom")).device());
        }
        VmStatus inserted = VmStatus.parse(ok("<GET_VM_STATUS VM_APPLET=\"CONNECTED\" DEVICE=\"CDROM\" "
                + "BOOT_OPTION=\"BOOT_ONCE\" WRITE_PROTECT=\"YES\" IMAGE_INSERTED=\"YES\" IMAGE_URL=\"http://h/a.iso\"/>"));
        assertTrue(inserted.appletConnected());
        assertTrue(inserted.imageInserted());
        assertTrue(inserted.writeProtected());
        assertEquals("http://h/a.iso", inserted.imageUrl());
    }

    // ---- LicenseInfo ----

    @Test
    public void licenseInfo() throws Exception {
        List<LicenseInfo> l = LicenseInfo.parseAll(Fixtures.load("ilo3", "get_all_licenses"));
        assertEquals(1, l.size());
        assertEquals("iLO 3 Advanced", l.get(0).type());
        assertEquals("FQL", l.get(0).licenseClass());
        assertFalse(l.get(0).installDate().isEmpty());

        LicenseInfo masked = LicenseInfo.parseAll(ok("<GET_ALL_LICENSES><LICENSE><LICENSE_TYPE VALUE=\"t\"/>"
                + "<LICENSE_KEY VALUE=\"ABCDE-FGHIJ-KLMNO-PQRST-UVWXY\"/></LICENSE></GET_ALL_LICENSES>")).get(0);
        assertEquals("*****-*****-*****-*****-UVWXY", masked.maskedKey());
        assertFalse(masked.toString().contains("UVWXY"));
        assertFalse(masked.toString().contains("ABCDE"));

        LicenseInfo fw = LicenseInfo.fromFirmware(FirmwareInfo.parse(Fixtures.load("ilo2", "get_fw_version")));
        assertEquals("iLO 2 Advanced", fw.type());
        assertEquals("", fw.maskedKey());
    }

    // ---- BootOrder ----

    @Test
    public void bootOrderIlo2UsesRanksAndDeviceAttribute() throws Exception {
        BootOrder b = BootOrder.parse(Fixtures.load("ilo2", "get_one_time_boot"),
                Fixtures.load("ilo2", "get_persistent_boot"));
        assertEquals("NORMAL", b.oneTime());
        assertEquals(Arrays.asList("CDROM", "FLOPPY", "USB", "HDD", "NETWORK"), b.persistent());
    }

    @Test
    public void bootOrderIlo3UsesOrderedDeviceElementsAndValueAttribute() throws Exception {
        BootOrder b = BootOrder.parse(Fixtures.load("ilo3", "get_one_time_boot"),
                Fixtures.load("ilo3", "get_persistent_boot"));
        assertEquals("NORMAL", b.oneTime());
        assertEquals(Arrays.asList("USB", "CDROM", "HDD", "FLOPPY", "NETWORK"), b.persistent());
    }

    // ---- HostData ----

    @Test
    public void hostData() throws Exception {
        HostData h2 = HostData.parse(Fixtures.load("ilo2", "get_host_data"));
        assertEquals("ProLiant ML350 G6", h2.productName());
        assertEquals(2, h2.ofType(4).size());
        assertEquals("Proc 1", h2.ofType(4).get(0).field("Label"));
        assertEquals("REDACTED", h2.ofType(1).get(0).field("Serial Number"));
        assertEquals("ProLiant ML110 G7", HostData.parse(Fixtures.load("ilo3", "get_host_data")).productName());
    }

    // ---- Readings ----

    @Test
    public void simpleReadings() throws Exception {
        assertEquals("HP-PROLIANT-ML3", Readings.serverName(Fixtures.load("ilo2", "get_server_name")));
        assertEquals("ml110-G7", Readings.serverName(Fixtures.load("ilo3", "get_server_name")));
        assertFalse(Readings.uidOn(Fixtures.load("ilo2", "get_uid_status")));
        assertEquals(Long.valueOf(3719528L), Readings.powerOnMinutes(Fixtures.load("ilo2", "get_server_power_on_time")));
        assertEquals("No", Readings.autoPowerMode(Fixtures.load("ilo2", "get_server_auto_pwr")));
        assertEquals("RESTORE", Readings.autoPowerMode(Fixtures.load("ilo3", "get_server_auto_pwr")));
        assertEquals("AUTO", Readings.powerSaverMode(Fixtures.load("ilo2", "get_host_power_saver_status")));
        assertEquals("ProLiant ML110 G7", Readings.productName(Fixtures.load("ilo3", "get_product_name")));
        assertEquals("OFF", Readings.powerCap(Fixtures.load("ilo2", "get_power_cap")));
        assertEquals("2.9", Readings.powerMicroVersion(Fixtures.load("ilo2", "get_host_pwr_micro_ver")));
        assertEquals("UNKNOWN", Readings.powerMicroVersion(Fixtures.load("ilo3", "get_host_pwr_micro_ver")));
        assertTrue(Readings.uidOn(ok("<GET_UID_STATUS UID=\"ON\"/>")));
        assertNull(Readings.powerOnMinutes(ok("<SERVER_POWER_ON_MINUTES VALUE=\"n/a\"/>")));
    }

    @Test
    public void powerRegulationAndReadings() throws Exception {
        PowerRegulation p2 = PowerRegulation.parse(Fixtures.load("ilo2", "get_pwreg"));
        assertEquals("OFF", p2.capMode());
        assertEquals("2", p2.efficiencyMode());
        assertEquals("DISABLED", p2.alertType());
        assertEquals(Integer.valueOf(0), p2.alertThreshold());
        PowerRegulation p3 = PowerRegulation.parse(Fixtures.load("ilo3", "get_pwreg"));
        assertEquals("", p3.capMode());
        assertEquals("3", p3.efficiencyMode());

        PowerReadings r = PowerReadings.parse(Fixtures.load("ilo2", "get_power_readings"));
        assertEquals(Integer.valueOf(0), r.presentWatts());
        assertEquals(Integer.valueOf(164), r.averageWatts());
        assertEquals(Integer.valueOf(331), r.maximumWatts());
        assertEquals(Integer.valueOf(156), r.minimumWatts());
        // iLO 2 allumée : pas de mesure instantanée (0 W), la moyenne sert de valeur principale
        assertFalse(r.hasPresent());
        assertEquals(Integer.valueOf(164), r.headlineWatts());
        assertTrue(r.headlineIsAverage());
        assertEquals("OFF", PowerReadings.parsePowerCap(Fixtures.load("ilo2", "get_power_cap")));
        // iLO 3 : le résumé de santé donne 0 W, donc aucune valeur à afficher
        PowerReadings summary = PowerReadings.fromHealth(
                HealthReport.parse(Fixtures.load("ilo3", "get_embedded_health")));
        assertEquals(Integer.valueOf(0), summary.presentWatts());
        assertNull(summary.headlineWatts());
        assertNull(PowerReadings.fromHealth(HealthReport.parse(Fixtures.load("ilo2", "get_embedded_health"))));
        PowerReadings basic = PowerReadings.parse(ok("<GET_POWER_READINGS>"
                + "<PRESENT_POWER_READING VALUE=\"275\" UNIT=\"Watts\"/></GET_POWER_READINGS>"));
        assertEquals(Integer.valueOf(275), basic.presentWatts());
        assertNull(basic.averageWatts());
        assertTrue(basic.hasPresent());
        assertEquals(Integer.valueOf(275), basic.headlineWatts());
        assertFalse(basic.headlineIsAverage());
    }

    @Test
    public void powerElementsRemainReadableWhenAnOptionalBatchCommandFails() throws Exception {
        RibclResult batch = RibclResult.parse("<RIBCL>"
                + "<POWER_SUPPLY_SUMMARY><PRESENT_POWER_READING VALUE=\"203 Watts\"/></POWER_SUPPLY_SUMMARY>"
                + "<GET_POWER_READINGS><PRESENT_POWER_READING VALUE=\"0\" UNIT=\"Watts\"/>"
                + "<AVERAGE_POWER_READING VALUE=\"164\" UNIT=\"Watts\"/></GET_POWER_READINGS>"
                + "<GET_POWER_CAP><POWER_CAP>&quot;350&quot;</POWER_CAP></GET_POWER_CAP>"
                + "<RESPONSE STATUS=\"0x003C\" MESSAGE=\"Feature not supported\"/></RIBCL>");
        PowerReadings readings = PowerReadings.fromReadingsElement(batch.first("GET_POWER_READINGS"));
        assertEquals(Integer.valueOf(0), readings.presentWatts());
        assertEquals(Integer.valueOf(164), readings.averageWatts());
        assertEquals("350", PowerReadings.fromPowerCapElement(batch.first("GET_POWER_CAP")));
        PowerReadings health = PowerReadings.fromHealthSummary(batch.first("POWER_SUPPLY_SUMMARY"));
        assertEquals(Integer.valueOf(203), health.presentWatts());
    }

    // ---- ValueMap ----

    @Test
    public void valueMapGenericReadings() throws Exception {
        ValueMap sso = ValueMap.parse(Fixtures.load("ilo3", "get_sso_settings"), "GET_SSO_SETTINGS");
        assertEquals("DISABLED", sso.get("TRUST_MODE"));
        assertEquals(6, sso.entries("USER_ROLE").size());
        assertEquals("Y", sso.entries("USER_ROLE").get(0).attribute("LOGIN_PRIV"));

        ValueMap dir = ValueMap.parse(Fixtures.load("ilo2", "get_dir_config"), "GET_DIR_CONFIG");
        assertEquals(Integer.valueOf(636), dir.integer("DIR_SERVER_PORT"));
        assertEquals(Boolean.FALSE, dir.bool("DIR_AUTHENTICATION_ENABLED"));
        assertNull(dir.get("DIR_SERVER_ABSENT"));

        ValueMap lang = ValueMap.parse(Fixtures.load("ilo3", "get_language"), "GET_LANGUAGE");
        assertEquals("en", lang.rootAttributes().get("LANG_ID"));

        ValueMap two = ValueMap.parse(Fixtures.load("ilo2", "get_twofactor_settings"), "GET_TWOFACTOR_SETTINGS");
        assertEquals(Boolean.FALSE, two.bool("AUTH_TWOFACTOR_ENABLE"));

        ValueMap fips = ValueMap.parse(Fixtures.load("ilo3", "get_fips_status"), "GET_FIPS_STATUS");
        assertEquals("Disabled", fips.get("FIPS_MODE"));
    }

    // ---- Échecs de commande ----

    @Test
    public void unsupportedStatusesAreReported() throws Exception {
        try {
            SnmpSettings.parse(Fixtures.load("ilo3", "get_power_readings"));
            fail("0x003C attendu");
        } catch (CommandFailedException e) {
            assertEquals("0x003C", e.code());
            assertTrue(e.isUnsupported());
        }
        try {
            PowerReadings.parse(Fixtures.load("ilo3", "get_power_readings"));
            fail("0x003C attendu");
        } catch (CommandFailedException e) {
            assertTrue(e.isUnsupported());
        }
        try {
            Readings.productName(Fixtures.load("ilo2", "get_asset_tag"));
            fail("0x0001 attendu");
        } catch (CommandFailedException e) {
            assertEquals("0x0001", e.code());
            assertTrue(e.isUnsupported());
        }
        try {
            ValueMap.parse(Fixtures.load("ilo2", "get_rack_settings"), "GET_RACK_SETTINGS");
            fail("0x002A attendu");
        } catch (CommandFailedException e) {
            assertEquals("0x002A", e.code());
            assertFalse("0x002A n'est pas un défaut de prise en charge", e.isUnsupported());
            assertTrue(e.getMessage().contains("NOT a rack server"));
        }
    }

    @Test
    public void missingElementIsAMalformedResponse() throws Exception {
        try {
            PowerState.parse(Fixtures.load("ilo2", "get_server_name"));
            fail("élément absent attendu");
        } catch (CommandFailedException e) {
            assertNull(e.code());
            assertFalse(e.isUnsupported());
        }
    }
}
