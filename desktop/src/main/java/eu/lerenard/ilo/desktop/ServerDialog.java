package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Detect;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.IloSessions;
import eu.lerenard.ilo.core.lo100.Lo100Status;
import eu.lerenard.ilo.core.model.PowerState;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.io.IOException;
import java.util.Locale;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;

/**
 * Assistant d'ajout / de modification d'un serveur : détection de la génération, récupération et confirmation de
 * l'empreinte TLS. Le mot de passe saisi n'est gardé qu'en mémoire.
 */
final class ServerDialog extends JDialog {
    private static final long serialVersionUID = 1L;
    private static final String AUTO = I18n.t("dialog.server.auto");

    private final ServerProfile profile;
    private final ProfileStore store;
    private final JTextField name = new JTextField(24);
    private final JTextField host = new JTextField(24);
    private final JTextField user = new JTextField(24);
    private final JPasswordField password = new JPasswordField(24);
    private final JCheckBox remember = new JCheckBox(I18n.f("Enregistrer le mot de passe (chiffré)"));
    private final JLabel generation = new JLabel(AUTO);
    private final JButton fp = new JButton(I18n.f("Récupérer l'empreinte du certificat"));
    private final JLabel fpTitle = new JLabel(I18n.f("Certificat TLS"));
    private final JLabel detected = new JLabel(" ");
    private final JLabel fingerprint = new JLabel(I18n.f("Aucune empreinte confirmée"));
    private final JButton save = new JButton(I18n.f("Enregistrer"));
    private String pinned;
    private String pinnedHost;
    private Generation pinnedGeneration;
    private Generation detectedGeneration;
    private String detectedHost;
    private boolean saved;

    private ServerDialog(Window owner, ServerProfile profile, boolean editing, ProfileStore store) {
        super(owner, editing ? I18n.f("Modifier le serveur") : I18n.f("Ajouter un serveur"), ModalityType.APPLICATION_MODAL);
        this.profile = profile;
        this.store = store;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        Ui.decorate(this);

        name.setText(profile.name);
        host.setText(profile.host);
        user.setText(profile.user);
        detectedGeneration = profile.generation;
        detectedHost = profile.host;
        generation.setText(label(profile.generation));
        pinned = profile.pinnedCertSha256;
        pinnedHost = profile.host;
        pinnedGeneration = profile.generation;
        String sess = SessionSecrets.hasStored(profile.id) ? null : SessionSecrets.get(profile.id);
        if (sess != null) {
            password.setText(sess);
        }
        remember.setSelected(!editing || SessionSecrets.hasStored(profile.id));

        JPanel form = new JPanel(new GridBagLayout());
        int row = 0;
        row = field(form, row, I18n.f("Nom"), name);
        row = field(form, row, I18n.f("Adresse (IP ou nom)"), host);
        row = field(form, row, I18n.f("Utilisateur"), user);
        row = field(form, row, I18n.f("Mot de passe"), password);
        row = field(form, row, "", remember);
        row = field(form, row, I18n.f("Contrôleur détecté"), generation);
        JButton detect = new JButton(I18n.f("Détecter"));
        detect.addActionListener(e -> detect());
        row = field(form, row, "", detect);
        row = field(form, row, "", detected);
        fp.addActionListener(e -> fetchFingerprint());
        row = field(form, fpTitle, row, fp);
        row = field(form, row, "", fingerprint);
        JButton test = new JButton(I18n.f("Tester la connexion (lecture seule)"));
        test.addActionListener(e -> testConnection());
        field(form, row, "", test);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton cancel = new JButton(I18n.f("Annuler"));
        cancel.addActionListener(e -> dispose());
        save.addActionListener(e -> save());
        buttons.add(cancel);
        buttons.add(save);
        getContentPane().add(form, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);
        showFingerprint();
        pack();
        setLocationRelativeTo(owner);
    }

    /** Ouvre l'assistant ; renvoie le profil enregistré, ou {@code null} si annulé. */
    static ServerProfile show(Window owner, ServerProfile existing, ProfileStore store) {
        ServerProfile p = existing == null ? new ServerProfile() : existing.copy();
        ServerDialog d = new ServerDialog(owner, p, existing != null, store);
        d.setVisible(true);
        return d.saved ? d.profile : null;
    }

    /** Libellé du contrôleur détecté. */
    static String label(Generation g) {
        if (g == null) {
            return AUTO;
        }
        return g == Generation.ILO2 ? "iLO 2" : g == Generation.ILO3 ? "iLO 3" : I18n.f("LO100 (IPMI, sans certificat TLS)");
    }

    /** Vrai si la détection doit être (re)faite : jamais faite, ou adresse modifiée depuis. */
    static boolean needsProbe(Generation detected, String detectedHost, String host) {
        return detected == null || detectedHost == null || !detectedHost.equals(host);
    }

    private Generation selected() {
        return detectedGeneration;
    }

    /**
     * Exécute {@code next} avec la génération du contrôleur : détectée par {@link Detect#probe} si ce n'est pas déjà
     * fait pour cette adresse (le LO100 est reconnu automatiquement, jamais choisi à la main).
     */
    private void withGeneration(Consumer<Generation> next) {
        String h = hostText();
        if (h.isEmpty()) {
            detected.setText(I18n.f("Saisir d'abord l'adresse."));
            return;
        }
        if (!needsProbe(detectedGeneration, detectedHost, h)) {
            next.accept(detectedGeneration);
            return;
        }
        detected.setText(I18n.f("Détection de {0}…", h));
        Background.run(() -> Detect.probe(h), r -> {
            applyDetection(h, r);
            next.accept(r.generation);
        }, e -> detected.setText(I18n.f("Détection impossible : {0}", Errors.describe(e))));
    }

    private void applyDetection(String h, Detect.Result r) {
        detectedGeneration = r.generation;
        detectedHost = h;
        generation.setText(label(r.generation));
        detected.setText(r.productName + " · " + (r.model == null ? I18n.f("modèle inconnu") : r.model)
                + (r.firmware == null ? "" : " · firmware " + r.firmware));
        if (name.getText().trim().isEmpty() && r.model != null) {
            name.setText(r.model);
        }
        showFingerprint();
        pack();
    }

    private static int field(JPanel form, JLabel label, int row, Component c) {
        GridBagConstraints g = new GridBagConstraints();
        g.gridy = row;
        g.insets = new Insets(3, 8, 3, 8);
        g.anchor = GridBagConstraints.WEST;
        g.gridx = 0;
        form.add(label, g);
        g.gridx = 1;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.weightx = 1;
        form.add(c, g);
        return row + 1;
    }

    private static int field(JPanel form, int row, String label, Component c) {
        GridBagConstraints g = new GridBagConstraints();
        g.gridy = row;
        g.insets = new Insets(3, 8, 3, 8);
        g.anchor = GridBagConstraints.WEST;
        g.gridx = 0;
        form.add(new JLabel(label), g);
        g.gridx = 1;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.weightx = 1;
        form.add(c, g);
        return row + 1;
    }

    private void showFingerprint() {
        boolean lo = selected() == Generation.LO100;
        fp.setVisible(!lo);
        fpTitle.setVisible(!lo);
        if (lo) {
            fingerprint.setText(I18n.f("Sans objet : le LO100 est lu en HTTP clair et IPMI chiffré, sans certificat TLS"));
        } else {
            fingerprint.setText(pinned == null ? I18n.f("Aucune empreinte confirmée") : Fingerprints.format(pinned));
        }
    }

    private String hostText() {
        return host.getText().trim();
    }

    // ---- actions ----------------------------------------------------------------------------------------

    private void detect() {
        detectedHost = null; // force une nouvelle sonde
        withGeneration(g -> { });
    }

    private void fetchFingerprint() {
        withGeneration(this::fetchFingerprint);
    }

    private void fetchFingerprint(Generation g) {
        String h = hostText();
        if (g == Generation.LO100) {
            return;
        }
        fingerprint.setText(I18n.f("Connexion à {0}…", h));
        Background.run(() -> IloSessions.fetchCertificateSha256(h, g), fp -> {
            boolean sameServer = h.equals(pinnedHost) && g == pinnedGeneration;
            if (pinned != null && sameServer) {
                if (pinned.equalsIgnoreCase(fp)) {
                    JOptionPane.showMessageDialog(this, I18n.f("Le certificat est identique à l'empreinte épinglée."),
                            I18n.f("Empreinte"), JOptionPane.INFORMATION_MESSAGE);
                } else if (TrustDialogs.confirmChanged(this, h, pinned, fp)) {
                    pinned = fp;
                }
            } else if (TrustDialogs.confirmFirst(this, h, fp)) {
                pinned = fp;
                pinnedHost = h;
                pinnedGeneration = g;
            }
            showFingerprint();
        }, e -> {
            showFingerprint();
            JOptionPane.showMessageDialog(this, I18n.f("Connexion impossible à {0} : {1}", h, Errors.describe(e)),
                    I18n.f("Empreinte"), JOptionPane.ERROR_MESSAGE);
        });
    }

    /** Lecture seule : l'état d'alimentation par RIBCL (iLO) ou IPMI (LO100). */
    private void testConnection() {
        withGeneration(this::testConnection);
    }

    private void testConnection(Generation g) {
        String pw = new String(password.getPassword());
        if (user.getText().trim().isEmpty() || pw.isEmpty()) {
            JOptionPane.showMessageDialog(this, I18n.f("Renseigner utilisateur et mot de passe."),
                    I18n.f("Test"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        IloServer s = new IloServer();
        s.id = profile.id;
        s.name = name.getText().trim();
        s.host = hostText();
        s.user = user.getText().trim();
        s.password = pw;
        s.generation = g;
        s.pinnedCertSha256 = g.isIlo() ? pinned : null;
        if (g.isIlo() && (pinned == null || !hostText().equals(pinnedHost))) {
            JOptionPane.showMessageDialog(this, I18n.f("Confirmer d'abord l'empreinte du certificat."), I18n.f("Test"),
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        detected.setText(I18n.f("Test en cours…"));
        Background.run(() -> {
            if (g == Generation.LO100) {
                return Lo100Status.powerOn(s) ? "ON" : "OFF";
            }
            IloSession session = SessionFactory.DEFAULT.open(s);
            try {
                return PowerState.parse(session.ribcl(
                        "<SERVER_INFO MODE=\"read\"><GET_HOST_POWER_STATUS/></SERVER_INFO>")).raw();
            } finally {
                session.close();
            }
        }, power -> detected.setText(I18n.f("Connexion réussie · serveur {0}", power.toUpperCase(Locale.ROOT))),
                e -> detected.setText(I18n.f("Échec : {0}", Errors.describe(e))));
    }

    private void save() {
        String err = null;
        if (name.getText().trim().isEmpty()) {
            err = I18n.f("Le nom est obligatoire.");
        } else if (hostText().isEmpty()) {
            err = I18n.f("L'adresse est obligatoire.");
        } else if (user.getText().trim().isEmpty()) {
            err = I18n.f("L'utilisateur est obligatoire.");
        }
        if (err != null) {
            JOptionPane.showMessageDialog(this, err, I18n.f("Enregistrer"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        withGeneration(this::save);
    }

    private void save(Generation g) {
        String err = null;
        if (name.getText().trim().isEmpty()) {
            err = I18n.f("Le nom est obligatoire.");
        } else if (hostText().isEmpty()) {
            err = I18n.f("L'adresse est obligatoire.");
        } else if (user.getText().trim().isEmpty()) {
            err = I18n.f("L'utilisateur est obligatoire.");
        } else if (g.isIlo() && (pinned == null || !hostText().equals(pinnedHost) || g != pinnedGeneration)) {
            err = I18n.f("Confirmer l'empreinte du certificat de cet iLO (« Récupérer l'empreinte »).");
        }
        if (err != null) {
            JOptionPane.showMessageDialog(this, err, I18n.f("Enregistrer"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        profile.name = name.getText().trim();
        profile.host = hostText();
        profile.user = user.getText().trim();
        profile.generation = g;
        profile.pinnedCertSha256 = g.isIlo() ? pinned : null;
        try {
            store.put(profile);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, I18n.f("Enregistrement impossible : {0}", e.getMessage()), I18n.f("Erreur"),
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        char[] pw = password.getPassword();
        String typed = new String(pw);
        java.util.Arrays.fill(pw, '\0');
        if (!typed.isEmpty()) {
            SessionSecrets.put(profile.id, typed);
        }
        if (!remember.isSelected()) {
            SessionSecrets.forgetStored(profile.id);
        } else if (!typed.isEmpty()) {
            storePassword(typed);
        } else if (!SessionSecrets.hasStored(profile.id)) {
            JOptionPane.showMessageDialog(this, I18n.f("Saisir un mot de passe pour pouvoir l'enregistrer."),
                    I18n.f("Mot de passe"), JOptionPane.INFORMATION_MESSAGE);
        }
        saved = true;
        dispose();
    }

    private void storePassword(String typed) {
        if (!VaultPrompts.ensureReady(this)) {
            JOptionPane.showMessageDialog(this, I18n.f("Mot de passe non enregistré : phrase secrète non définie."),
                    I18n.f("Mot de passe"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        try {
            SessionSecrets.vault().put(profile.id, typed);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, I18n.f("Mot de passe non enregistré : {0}", e.getMessage()), I18n.f("Mot de passe"),
                    JOptionPane.WARNING_MESSAGE);
        }
    }
}
