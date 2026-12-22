package eu.lerenard.ilo.desktop;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import java.awt.Color;
import java.awt.Font;
import java.awt.Window;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/** Non-secret UI preferences and Swing theme setup. */
final class UiPreferences {
    enum Language { AUTO, FRENCH, ENGLISH }
    enum Theme { AUTO, LIGHT, DARK }

    private static boolean darkMode;
    private static final Path FILE = ConfigDirs.defaultDir().resolve("ui.properties");
    private static Language language = Language.AUTO;
    private static Theme theme = Theme.AUTO;
    private static boolean vaultPassphrase;

    private UiPreferences() { }

    static void load() {
        Properties p = new Properties();
        try {
            if (Files.isRegularFile(FILE)) try (java.io.Reader r = Files.newBufferedReader(FILE)) { p.load(r); }
        } catch (IOException ignored) { }
        try { language = Language.valueOf(p.getProperty("language", "AUTO")); } catch (IllegalArgumentException ignored) { }
        try { theme = Theme.valueOf(p.getProperty("theme", "AUTO")); } catch (IllegalArgumentException ignored) { }
        vaultPassphrase = Boolean.parseBoolean(p.getProperty("vaultPassphrase", "false"));
        I18n.setLocale(language == Language.AUTO ? Locale.getDefault() : language == Language.FRENCH ? Locale.FRENCH : Locale.ENGLISH);
        applyTheme();
    }

    static Language language() { return language; }
    static Theme theme() { return theme; }
    static Color accent() { return new Color(darkMode ? 0x4CC2FF : 0x0067C0); }
    static boolean dark() { return darkMode; }
    /** Vrai : le coffre des mots de passe est protégé par une phrase secrète saisie ; faux : par une clé locale. */
    static boolean vaultPassphrase() { return vaultPassphrase; }
    static void vaultPassphrase(boolean value) { vaultPassphrase = value; save(); }
    static void language(Language value) { language = value; save(); I18n.setLocale(value == Language.AUTO ? Locale.getDefault() : value == Language.FRENCH ? Locale.FRENCH : Locale.ENGLISH); }
    static void theme(Theme value) { theme = value; save(); applyTheme(); }

    private static void save() {
        Properties p = new Properties(); p.setProperty("language", language.name()); p.setProperty("theme", theme.name()); p.setProperty("vaultPassphrase", Boolean.toString(vaultPassphrase));
        try { Files.createDirectories(FILE.getParent()); try (java.io.Writer w = Files.newBufferedWriter(FILE)) { p.store(w, "iLO Renard UI preferences"); } }
        catch (IOException ignored) { }
    }

    private static boolean systemDark() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.startsWith("windows")) {
                Process p = new ProcessBuilder("reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "/v", "AppsUseLightTheme").redirectErrorStream(true).start();
                String s = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); p.waitFor(); return s.matches("(?s).*AppsUseLightTheme\\s+REG_DWORD\\s+0x0\\s*.*");
            }
            if (System.getenv("GTK_THEME") != null && System.getenv("GTK_THEME").toLowerCase(Locale.ROOT).contains("dark")) return true;
            if (os.contains("linux")) {
                Process p = new ProcessBuilder("gsettings", "get", "org.gnome.desktop.interface", "color-scheme").redirectErrorStream(true).start();
                String s = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); p.waitFor(); return s.toLowerCase(Locale.ROOT).contains("dark");
            }
        } catch (Exception ignored) { }
        return false;
    }

    static void applyTheme() {
        boolean dark = theme == Theme.DARK || theme == Theme.AUTO && systemDark();
        darkMode = dark;
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
        FlatLaf.setUseNativeWindowDecorations(false); // barre de titre système : décorations natives FlatLaf non vérifiées sous Windows
        JFrame.setDefaultLookAndFeelDecorated(false);
        JDialog.setDefaultLookAndFeelDecorated(false);
        try {
            UIManager.setLookAndFeel(dark ? new FlatDarkLaf() : new FlatLightLaf());
        } catch (Exception ignored) {
            return;
        }
        Color accent = accent();
        UIManager.put("Component.arc", 10);
        UIManager.put("Button.arc", 10);
        UIManager.put("TextComponent.arc", 8);
        UIManager.put("Component.focusWidth", 1);
        UIManager.put("Component.focusColor", accent);
        UIManager.put("Component.focusedBorderColor", accent);
        UIManager.put("Button.background", dark ? new Color(0x383B40) : new Color(0xF5F7FA));
        UIManager.put("Button.hoverBackground", dark ? new Color(0x454A50) : new Color(0xE9F2FC));
        UIManager.put("Button.pressedBackground", dark ? new Color(0x2D3034) : new Color(0xDCEBFA));
        UIManager.put("Button.borderColor", dark ? new Color(0x4A4E54) : new Color(0xD7DDE5));
        UIManager.put("TabbedPane.showTabSeparators", true);
        UIManager.put("TabbedPane.tabArc", 8);
        UIManager.put("TabbedPane.contentSeparatorHeight", 1);
        UIManager.put("ScrollBar.width", 12);
        Font defaultFont = windows ? new Font("Segoe UI", Font.PLAIN, 13) : UIManager.getFont("defaultFont");
        if (defaultFont != null) UIManager.put("defaultFont", defaultFont);
        Ui.OK = dark ? new Color(0x6FD58A) : new Color(0x187A3D);
        Ui.WARN = dark ? new Color(0xFFC36A) : new Color(0xA94B00);
        Ui.BAD = dark ? new Color(0xFF7777) : new Color(0xB3261E);
        Ui.NEUTRAL = dark ? new Color(0x9CCBEB) : new Color(0x526B7A);
        for (Window window : Window.getWindows()) {
            SwingUtilities.updateComponentTreeUI(window);
            window.invalidate();
            window.validate();
            window.repaint();
        }
    }
}
