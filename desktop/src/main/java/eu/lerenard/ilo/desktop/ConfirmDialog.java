package eu.lerenard.ilo.desktop;

import java.awt.Component;
import javax.swing.JOptionPane;

/** Confirmations à deux temps ; chaque étape nomme le serveur et l'action. Le bouton par défaut est toujours « Annuler ». */
public final class ConfirmDialog {
    private ConfirmDialog() {
    }

    static String firstMessage(String serverName, String action) {
        return I18n.t("app.confirm.first", serverName, action);
    }

    static String secondMessage(String serverName, String action) {
        return I18n.t("app.confirm.last", action, serverName);
    }

    /** Vrai seulement si l'utilisateur confirme les deux étapes. À appeler depuis le thread Swing. */
    public static boolean confirmTwice(Component parent, String serverName, String action) {
        if (!ask(parent, I18n.t("app.confirm.title_first", serverName), firstMessage(serverName, action), I18n.t("app.confirm.continue"))) {
            return false;
        }
        return ask(parent, I18n.t("app.confirm.title_last", serverName), secondMessage(serverName, action), I18n.t("app.confirm.confirm"));
    }

    /** Confirmation simple (écriture de faible gravité). */
    public static boolean confirmOnce(Component parent, String serverName, String action) {
        return ask(parent, I18n.t("app.confirm.title_once", serverName), firstMessage(serverName, action), I18n.t("app.confirm.confirm"));
    }

    private static boolean ask(Component parent, String title, String message, String yes) {
        Object[] options = {yes, I18n.t("app.cancel")};
        int r = JOptionPane.showOptionDialog(parent, message, title, JOptionPane.DEFAULT_OPTION,
                JOptionPane.WARNING_MESSAGE, null, options, options[1]);
        return r == 0;
    }
}
