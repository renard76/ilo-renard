package eu.lerenard.ilo.desktop;

import java.awt.Component;
import java.util.Arrays;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.BoxLayout;

/** Demande du mot de passe : gardé en mémoire pour la session ; enregistré seulement via la fiche du serveur. */
final class PasswordPrompt {
    private PasswordPrompt() {
    }

    /** Mot de passe saisi, ou {@code null} si annulé. Thread Swing. */
    static String ask(Component parent, String serverName, String user, String reason) {
        JPasswordField field = new JPasswordField(24);
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        if (reason != null) {
            panel.add(new JLabel(reason));
        }
        panel.add(new JLabel(I18n.t("app.password.prompt", user, serverName)));
        panel.add(field);
        field.addAncestorListener(new javax.swing.event.AncestorListener() {
            @Override
            public void ancestorAdded(javax.swing.event.AncestorEvent event) {
                field.requestFocusInWindow();
            }

            @Override
            public void ancestorRemoved(javax.swing.event.AncestorEvent event) {
            }

            @Override
            public void ancestorMoved(javax.swing.event.AncestorEvent event) {
            }
        });
        int r = JOptionPane.showConfirmDialog(parent, panel, I18n.t("app.password.title", serverName),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        char[] pw = field.getPassword();
        try {
            return r == JOptionPane.OK_OPTION && pw.length > 0 ? new String(pw) : null;
        } finally {
            Arrays.fill(pw, '\0');
        }
    }
}
