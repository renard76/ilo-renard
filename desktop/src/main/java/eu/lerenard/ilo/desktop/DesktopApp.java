package eu.lerenard.ilo.desktop;

import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.io.PrintStream;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

/** Application de bureau « iLO Renard » (Linux et Windows) pour HP iLO 2, iLO 3 et LO100. */
public final class DesktopApp {
    static final String VERSION = "1.3.2";

    private DesktopApp() {
    }

    static String usage() {
        return I18n.t("app.usage.title", VERSION) + "\n"
                + "\n" + I18n.t("app.usage.usage", VERSION) + "\n"
                + "\n" + I18n.t("app.usage.help") + "\n"
                + I18n.t("app.usage.version") + "\n"
                + I18n.t("app.usage.config") + "\n"
                + "\n" + I18n.t("app.usage.profiles") + "\n  " + ConfigDirs.defaultDir() + "\n"
                + I18n.t("app.usage.passwords");
    }

    /**
     * Point d'entrée. Les options informatives s'exécutent sans interface graphique et sans aucun accès réseau.
     */
    public static void main(String[] args) {
        if (handleOptions(args, System.out, System.err)) {
            return;
        }
        if (GraphicsEnvironment.isHeadless()) {
            System.err.println(I18n.t("app.no_graphics"));
            System.exit(2);
            return;
        }
        SwingUtilities.invokeLater(DesktopApp::start);
    }

    /** Traite les options ; vrai si le programme doit s'arrêter là. */
    static boolean handleOptions(String[] args, PrintStream out, PrintStream err) {
        for (String a : args) {
            switch (a) {
                case "--help":
                case "-h":
                    out.println(usage());
                    return true;
                case "--version":
                    out.println(I18n.t("app.version", VERSION));
                    return true;
                case "--config-dir":
                    out.println(ConfigDirs.defaultDir());
                    return true;
                default:
                    err.println(I18n.t("app.unknown_option", a) + "\n\n" + usage());
                    return true;
            }
        }
        return false;
    }

    private static void start() {
        UiPreferences.load();
        ProfileStore store;
        try {
            store = ProfileStore.shared();
        } catch (IOException e) {
            JOptionPane.showMessageDialog(null, I18n.t("app.profiles_read_error", e.getMessage()), "iLO Renard",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        MainWindow w = new MainWindow(store);
        w.setVisible(true);
        w.announceRecovery();
    }
}
