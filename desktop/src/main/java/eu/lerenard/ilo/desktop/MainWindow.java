package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.IloServer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSeparator;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.UIManager;

/** Liste des serveurs enregistrés : ouvrir le tableau de bord ou la console, ajouter, modifier, supprimer. */
final class MainWindow extends JFrame {
    private static final long serialVersionUID = 1L;

    private final ProfileStore store;
    private final DefaultListModel<ServerProfile> model = new DefaultListModel<>();
    private final JList<ServerProfile> list = new JList<>(model);
    private boolean quitting;

    MainWindow(ProfileStore store) {
        super("iLO Renard");
        this.store = store;
        Ui.decorate(this);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                quit();
            }
        });

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(64);
        list.setBorder(BorderFactory.createEmptyBorder(5, 6, 5, 6));
        list.setCellRenderer(new ListCellRenderer<ServerProfile>() {
            @Override
            public Component getListCellRendererComponent(JList<? extends ServerProfile> l, ServerProfile p, int index,
                    boolean selected, boolean focus) {
                Color background = selected ? UIManager.getColor("List.selectionBackground") : l.getBackground();
                Color foreground = selected ? UIManager.getColor("List.selectionForeground") : l.getForeground();
                JPanel row = new JPanel(new BorderLayout(12, 3));
                row.setOpaque(true);
                row.setBackground(background);
                row.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
                Color accent = UiPreferences.accent();
                JLabel badge = new JLabel(generationLabel(p));
                badge.setOpaque(true);
                badge.setBackground(selected ? accent : new Color(UiPreferences.dark() ? 0x343B42 : 0xE7F1FB));
                badge.setForeground(selected ? (UiPreferences.dark() ? new Color(0x10212C) : Color.WHITE)
                        : new Color(UiPreferences.dark() ? 0xB8DDF5 : 0x005A9E));
                badge.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
                JLabel name = new JLabel(p.toString());
                name.setFont(name.getFont().deriveFont(Font.BOLD));
                name.setForeground(foreground);
                JLabel address = new JLabel(p.host + "  ·  " + p.user);
                address.setForeground(selected ? foreground : UIManager.getColor("Label.disabledForeground"));
                JPanel text = new JPanel(new BorderLayout(0, 3));
                text.setOpaque(false);
                text.add(name, BorderLayout.NORTH);
                text.add(address, BorderLayout.CENTER);
                row.add(badge, BorderLayout.WEST);
                row.add(text, BorderLayout.CENTER);
                return row;
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    openDashboard();
                }
            }
        });

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 8));
        JButton dashboard = button(I18n.t("app.button.dashboard"), e -> openDashboard());
        dashboard.setBackground(UiPreferences.accent());
        dashboard.setForeground(UiPreferences.dark() ? new Color(0x10212C) : Color.WHITE);
        dashboard.setFont(dashboard.getFont().deriveFont(Font.BOLD));
        dashboard.putClientProperty("JButton.buttonType", "borderless");
        bar.add(dashboard);
        bar.add(button(I18n.t("app.button.console"), e -> openConsole()));
        bar.add(button(I18n.t("app.button.fleet"), e -> new FleetWindow(store).setVisible(true)));
        bar.add(new JSeparator(JSeparator.VERTICAL));
        bar.add(button(I18n.t("app.button.add"), e -> add()));
        bar.add(button(I18n.t("app.button.edit"), e -> edit()));
        bar.add(button(I18n.t("app.button.delete"), e -> remove()));

        JMenuBar menus = new JMenuBar();

        JMenu file = new JMenu(I18n.t("app.menu.file"));
        file.add(menuItem(I18n.t("app.quit"), e -> quit()));

        JMenu servers = new JMenu(I18n.f("Serveurs"));
        servers.add(menuItem(I18n.t("app.button.dashboard"), e -> openDashboard()));
        servers.add(menuItem(I18n.t("app.button.console"), e -> openConsole()));
        servers.add(menuItem(I18n.t("app.button.fleet"), e -> new FleetWindow(store).setVisible(true)));
        servers.addSeparator();
        servers.add(menuItem(I18n.t("app.button.add"), e -> add()));
        servers.add(menuItem(I18n.t("app.button.edit"), e -> edit()));
        servers.add(menuItem(I18n.t("app.button.delete"), e -> remove()));

        JMenu options = new JMenu(I18n.f("Options"));
        JMenu language = new JMenu(I18n.t("app.menu.language"));
        addChoice(language, I18n.t("app.language.auto"), UiPreferences.language() == UiPreferences.Language.AUTO,
                () -> { UiPreferences.language(UiPreferences.Language.AUTO); restartPrompt(); });
        addChoice(language, I18n.t("app.language.french"), UiPreferences.language() == UiPreferences.Language.FRENCH,
                () -> { UiPreferences.language(UiPreferences.Language.FRENCH); restartPrompt(); });
        addChoice(language, I18n.t("app.language.english"), UiPreferences.language() == UiPreferences.Language.ENGLISH,
                () -> { UiPreferences.language(UiPreferences.Language.ENGLISH); restartPrompt(); });
        JMenu theme = new JMenu(I18n.t("app.menu.theme"));
        addChoice(theme, I18n.t("app.theme.auto"), UiPreferences.theme() == UiPreferences.Theme.AUTO,
                () -> applyTheme(UiPreferences.Theme.AUTO));
        addChoice(theme, I18n.t("app.theme.light"), UiPreferences.theme() == UiPreferences.Theme.LIGHT,
                () -> applyTheme(UiPreferences.Theme.LIGHT));
        addChoice(theme, I18n.t("app.theme.dark"), UiPreferences.theme() == UiPreferences.Theme.DARK,
                () -> applyTheme(UiPreferences.Theme.DARK));
        JMenu passwords = new JMenu(I18n.f("Mots de passe"));
        passwords.add(menuItem(I18n.t("app.forget_passwords"), e -> SessionSecrets.forgetAll()));
        javax.swing.JCheckBoxMenuItem passphrase = new javax.swing.JCheckBoxMenuItem(
                I18n.f("Demander une phrase secrète pour les nouveaux mots de passe enregistrés"), UiPreferences.vaultPassphrase());
        passphrase.addActionListener(e -> {
            UiPreferences.vaultPassphrase(passphrase.isSelected());
            JOptionPane.showMessageDialog(this, I18n.f("Ce choix s'applique au prochain coffre créé. Pour l'appliquer aux mots de passe déjà enregistrés, utilisez « Supprimer tous les mots de passe enregistrés » puis enregistrez-les de nouveau."),
                    I18n.f("Mots de passe"), JOptionPane.INFORMATION_MESSAGE);
        });
        passwords.add(passphrase);
        passwords.add(menuItem(I18n.f("Supprimer tous les mots de passe enregistrés…"), e -> deleteStoredPasswords()));
        options.add(language);
        options.add(theme);
        options.add(passwords);

        JMenu help = new JMenu(I18n.f("Aide"));
        help.add(menuItem(I18n.f("Ouvrir le dossier de configuration"), e -> openConfigFolder()));
        help.add(menuItem(I18n.f("À propos"), e -> JOptionPane.showMessageDialog(this,
                I18n.t("app.version", DesktopApp.VERSION) + "\n" + ConfigDirs.defaultDir(), I18n.f("À propos"),
                JOptionPane.INFORMATION_MESSAGE)));

        menus.add(file);
        menus.add(servers);
        menus.add(options);
        menus.add(help);
        setJMenuBar(menus);

        VaultPrompts.install(this);

        getContentPane().add(bar, BorderLayout.NORTH);
        getContentPane().add(new JScrollPane(list), BorderLayout.CENTER);
        getContentPane().add(Ui.padded(new JLabel(I18n.t("app.profile_hint", escape(store.file().toString()))), 6),
                BorderLayout.SOUTH);
        reload();
        setSize(780, 420);
        setLocationRelativeTo(null);
    }
    private static JMenuItem menuItem(String label, java.awt.event.ActionListener action) {
        JMenuItem item = new JMenuItem(label);
        item.addActionListener(action);
        return item;
    }

    private void deleteStoredPasswords() {
        int answer = JOptionPane.showConfirmDialog(this,
                I18n.f("Supprimer tous les mots de passe enregistrés ? Ils seront redemandés à la prochaine ouverture de chaque serveur."),
                I18n.f("Mots de passe"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) {
            return;
        }
        try {
            SessionSecrets.forgetAll();
            SessionSecrets.useVault(null);
            java.nio.file.Files.deleteIfExists(ConfigDirs.defaultDir().resolve(SecretVault.FILE_NAME));
            LocalVaultKey.delete();
        } catch (java.io.IOException e) {
            JOptionPane.showMessageDialog(this, e.getMessage(), I18n.f("Mots de passe"), JOptionPane.ERROR_MESSAGE);
        }
    }

    private void openConfigFolder() {
        try {
            java.nio.file.Files.createDirectories(ConfigDirs.defaultDir());
            java.awt.Desktop.getDesktop().open(ConfigDirs.defaultDir().toFile());
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, ConfigDirs.defaultDir().toString(), I18n.f("Dossier de configuration"),
                    JOptionPane.INFORMATION_MESSAGE);
        }
    }

    private static void addChoice(JMenu menu, String label, boolean selected, Runnable action) {
        javax.swing.JRadioButtonMenuItem item = new javax.swing.JRadioButtonMenuItem(label, selected);
        item.addActionListener(e -> action.run());
        menu.add(item);
    }

    private void restartPrompt() {
        JOptionPane.showMessageDialog(this, I18n.t("app.language_restart"),
                I18n.t("app.menu.language"), JOptionPane.INFORMATION_MESSAGE);
    }

    private void applyTheme(UiPreferences.Theme value) {
        UiPreferences.theme(value);
        for (java.awt.Window window : java.awt.Window.getWindows()) {
            javax.swing.SwingUtilities.updateComponentTreeUI(window);
        }
    }

    private void quit() {
        if (quitting) {
            return;
        }
        quitting = true;
        setTitle(I18n.t("app.close_media_title"));
        setEnabled(false);
        ServerWindow.closeAll().whenComplete((unused, failure) -> Ui.edt(() -> {
            if (failure != null) {
                setEnabled(true);
                JOptionPane.showMessageDialog(this, I18n.t("app.media_eject_error", Errors.describe(failure)),
                        I18n.t("app.media_title"), JOptionPane.ERROR_MESSAGE);
            }
            dispose();
        }));
    }

    private JButton button(String text, java.awt.event.ActionListener l) {
        JButton b = new JButton(text);
        Ui.flatButton(b);
        b.addActionListener(l);
        return b;
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String generationLabel(ServerProfile p) {
        if (p.generation == null) {
            return I18n.t("app.generation_unknown");
        }
        switch (p.generation) {
            case ILO2:
                return "iLO 2";
            case ILO3:
                return "iLO 3";
            default:
                return p.generation.name();
        }
    }

    private void reload() {
        model.clear();
        for (ServerProfile p : store.list()) {
            model.addElement(p);
        }
        if (!model.isEmpty() && list.getSelectedIndex() < 0) {
            list.setSelectedIndex(0);
        }
    }

    private ServerProfile selected() {
        ServerProfile p = list.getSelectedValue();
        if (p == null) {
            JOptionPane.showMessageDialog(this, I18n.t("app.select_server"), "iLO Renard",
                    JOptionPane.INFORMATION_MESSAGE);
        }
        return p;
    }

    private void openDashboard() {
        ServerProfile p = selected();
        if (p != null) {
            ServerWindow.open(this, p, store);
        }
    }

    private void openConsole() {
        ServerProfile p = selected();
        if (p == null) {
            return;
        }
        IloServer s = p.toServer(SessionSecrets.get(p.id));
        DesktopConsole.show(this, s);
    }

    private void add() {
        if (ServerDialog.show(this, null, store) != null) {
            reload();
        }
    }

    private void edit() {
        ServerProfile p = selected();
        if (p != null && ServerDialog.show(this, p, store) != null) {
            reload();
        }
    }

    private void remove() {
        ServerProfile p = selected();
        if (p == null) {
            return;
        }
        int r = JOptionPane.showConfirmDialog(this, I18n.t("app.remove_confirm", p),
                I18n.t("app.button.delete"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (r == JOptionPane.OK_OPTION) {
            try {
                store.remove(p.id);
            } catch (IOException e) {
                JOptionPane.showMessageDialog(this, I18n.t("app.delete_error", e.getMessage()), I18n.t("app.error"),
                        JOptionPane.ERROR_MESSAGE);
            }
            reload();
        }
    }

    void announceRecovery() {
        if (store.recoveredFrom() != null) {
            JOptionPane.showMessageDialog(this, I18n.t("app.profiles_recovered", store.recoveredFrom()),
                    "iLO Renard", JOptionPane.WARNING_MESSAGE);
        }
    }
}
