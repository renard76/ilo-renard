package eu.lerenard.ilo.desktop;

import java.awt.Component;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;

/** Fenêtres de création et de déverrouillage du {@link SecretVault}. */
final class VaultPrompts {
    private static final int ATTEMPTS = 3;

    private VaultPrompts() {
    }

    /** Branche la demande de phrase secrète sur {@link SessionSecrets} ; {@code parent} peut être nul. */
    static void install(Component parent) {
        SessionSecrets.setUnlocker(() -> unlock(parent));
    }

    /** Déverrouille le coffre existant (trois essais). Utilisable depuis tout thread. */
    static boolean unlock(Component parent) {
        return onSwing(() -> {
            try {
                SecretVault v = SessionSecrets.vault();
                if (!v.isUnlocked() && LocalVaultKey.exists()) {
                    char[] local = LocalVaultKey.read();
                    if (local != null) {
                        try {
                            v.unlock(local);
                        } finally {
                            Arrays.fill(local, '\0');
                        }
                        if (v.isUnlocked()) {
                            return true;
                        }
                    }
                }
                for (int i = 0; i < ATTEMPTS && !v.isUnlocked(); i++) {
                    char[] pass = ask(parent, I18n.t(i == 0 ? "app.vault.unlock" : "app.vault.retry"));
                    if (pass == null) {
                        return false;
                    }
                    try {
                        v.unlock(pass);
                    } finally {
                        Arrays.fill(pass, '\0');
                    }
                }
                return v.isUnlocked();
            } catch (IOException e) {
                JOptionPane.showMessageDialog(parent, I18n.t("app.vault.unreadable", e.getMessage()), I18n.t("app.vault.title"),
                        JOptionPane.ERROR_MESSAGE);
                return false;
            }
        });
    }

    /** Crée le coffre (nouvelle phrase secrète saisie deux fois) ou le déverrouille. Utilisable depuis tout thread. */
    static boolean ensureReady(Component parent) {
        return onSwing(() -> {
            try {
                SecretVault v = SessionSecrets.vault();
                if (v.isUnlocked()) {
                    return true;
                }
                if (v.exists()) {
                    return unlock(parent);
                }
                if (!UiPreferences.vaultPassphrase()) {
                    char[] local = LocalVaultKey.create();
                    try {
                        v.create(local);
                    } finally {
                        Arrays.fill(local, '\0');
                    }
                    return true;
                }
                LocalVaultKey.delete();
                String info = I18n.t("app.vault.create_help");
                char[] first = ask(parent, info);
                if (first == null) {
                    return false;
                }
                char[] second = ask(parent, I18n.t("app.vault.confirm"));
                try {
                    if (second == null || !Arrays.equals(first, second)) {
                        JOptionPane.showMessageDialog(parent, I18n.t("app.vault.mismatch"),
                                I18n.t("app.vault.title"), JOptionPane.WARNING_MESSAGE);
                        return false;
                    }
                    v.create(first);
                    return true;
                } finally {
                    Arrays.fill(first, '\0');
                    if (second != null) {
                        Arrays.fill(second, '\0');
                    }
                }
            } catch (IOException e) {
                JOptionPane.showMessageDialog(parent, e.getMessage(), I18n.t("app.vault.title"),
                        JOptionPane.WARNING_MESSAGE);
                return false;
            }
        });
    }

    private static char[] ask(Component parent, String message) {
        JPasswordField field = new JPasswordField(24);
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.add(new JLabel("<html><body style='width:340px'>" + message + "</body></html>"));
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
        int r = JOptionPane.showConfirmDialog(parent, panel, I18n.t("app.vault.title"), JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE);
        char[] pass = field.getPassword();
        if (r != JOptionPane.OK_OPTION || pass.length == 0) {
            Arrays.fill(pass, '\0');
            return null;
        }
        return pass;
    }

    private static boolean onSwing(java.util.function.BooleanSupplier work) {
        if (SwingUtilities.isEventDispatchThread()) {
            return work.getAsBoolean();
        }
        AtomicBoolean result = new AtomicBoolean();
        try {
            SwingUtilities.invokeAndWait(() -> result.set(work.getAsBoolean()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (InvocationTargetException e) {
            return false;
        }
        return result.get();
    }
}
