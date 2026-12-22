package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSessions;
import java.awt.Component;
import java.io.IOException;
import javax.swing.JOptionPane;

/**
 * Épinglage du certificat (TOFU) : la première empreinte est montrée et doit être confirmée ; un changement est
 * refusé tant que l'utilisateur ne l'accepte pas explicitement (bouton par défaut : refuser).
 */
final class TrustDialogs {
    private TrustDialogs() {
    }

    static String firstMessage(String host, String fingerprint) {
        return I18n.t("dialog.trust.first_message", host, Fingerprints.format(fingerprint));
    }

    static String changedMessage(String host, String expected, String observed) {
        return I18n.t("dialog.trust.changed_message", host, Fingerprints.format(expected), Fingerprints.format(observed));
    }

    /** Vrai si l'utilisateur épingle cette première empreinte. */
    static boolean confirmFirst(Component parent, String host, String fingerprint) {
        return ask(parent, I18n.t("dialog.trust.pin_title"), firstMessage(host, fingerprint),
                I18n.t("dialog.trust.trust"), false);
    }

    /** Vrai seulement si l'utilisateur accepte explicitement la nouvelle empreinte. */
    static boolean confirmChanged(Component parent, String host, String expected, String observed) {
        return ask(parent, I18n.t("dialog.trust.changed_title"), changedMessage(host, expected, observed),
                I18n.t("dialog.trust.trust_new"), true);
    }

    private static boolean ask(Component parent, String title, String message, String yes, boolean warn) {
        Object[] options = {yes, I18n.t("dialog.trust.reject")};
        int r = JOptionPane.showOptionDialog(parent, message, title, JOptionPane.DEFAULT_OPTION,
                warn ? JOptionPane.ERROR_MESSAGE : JOptionPane.QUESTION_MESSAGE, null, options, options[1]);
        return r == 0;
    }

    /**
     * Récupère l'empreinte (hors thread Swing) puis la fait confirmer, enregistre le profil avec elle et appelle
     * {@code onPinned} sur le thread Swing. Appelé quand un profil n'a pas d'empreinte.
     */
    static void pinFirst(Component parent, ServerProfile p, ProfileStore store, Runnable onPinned) {
        Background.run(() -> IloSessions.fetchCertificateSha256(p.host, p.generation), fp -> {
            if (confirmFirst(parent, p.host, fp)) {
                p.pinnedCertSha256 = fp;
                try {
                    if (store != null && store.find(p.id) != null) {
                        store.put(p);
                    }
                } catch (IOException e) {
                    JOptionPane.showMessageDialog(parent, I18n.t("dialog.trust.save_failed", e.getMessage()),
                            I18n.t("dialog.trust.error"), JOptionPane.ERROR_MESSAGE);
                }
                onPinned.run();
            }
        }, e -> JOptionPane.showMessageDialog(parent, I18n.t("dialog.trust.connection_failed", p.host, Errors.describe(e)),
                I18n.t("dialog.trust.error"), JOptionPane.ERROR_MESSAGE));
    }

    /** Empreinte vue différente : demande, et si acceptée met à jour le profil. Vrai si acceptée. */
    static boolean acceptChange(Component parent, ServerProfile p, ProfileStore store, String observed,
            IloServer live) {
        if (!confirmChanged(parent, p.host, p.pinnedCertSha256, observed)) {
            return false;
        }
        p.pinnedCertSha256 = observed;
        if (live != null) {
            live.pinnedCertSha256 = observed;
        }
        try {
            if (store != null && store.find(p.id) != null) {
                store.put(p);
            }
        } catch (IOException e) {
            JOptionPane.showMessageDialog(parent, I18n.t("dialog.trust.save_failed", e.getMessage()),
                    I18n.t("dialog.trust.error"), JOptionPane.ERROR_MESSAGE);
        }
        return true;
    }
}
