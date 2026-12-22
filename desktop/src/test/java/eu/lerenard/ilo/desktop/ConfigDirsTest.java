package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;

import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

public class ConfigDirsTest {
    @Test
    public void windowsUsesAppData() {
        Map<String, String> env = new HashMap<>();
        env.put("APPDATA", "C:\\Users\\Zoe\\AppData\\Roaming");
        assertEquals(Paths.get("C:\\Users\\Zoe\\AppData\\Roaming", "iLO Renard"),
                ConfigDirs.resolve("Windows 11", env, "C:\\Users\\Zoe"));
    }

    @Test
    public void windowsWithoutAppDataFallsBackToRoaming() {
        assertEquals(Paths.get("/h", "AppData", "Roaming", "iLO Renard"),
                ConfigDirs.resolve("Windows 10", new HashMap<>(), "/h"));
    }

    @Test
    public void linuxUsesDotConfig() {
        assertEquals(Paths.get("/home/zoe/.config/ilo-renard"),
                ConfigDirs.resolve("Linux", new HashMap<>(), "/home/zoe"));
    }

    @Test
    public void linuxHonoursXdgConfigHome() {
        Map<String, String> env = new HashMap<>();
        env.put("XDG_CONFIG_HOME", "/data/cfg");
        assertEquals(Paths.get("/data/cfg/ilo-renard"), ConfigDirs.resolve("Linux", env, "/home/zoe"));
    }

    @Test
    public void linuxIgnoresRelativeXdgConfigHome() {
        Map<String, String> env = new HashMap<>();
        env.put("XDG_CONFIG_HOME", "relative");
        assertEquals(Paths.get("/home/zoe/.config/ilo-renard"), ConfigDirs.resolve("Linux", env, "/home/zoe"));
    }
}
