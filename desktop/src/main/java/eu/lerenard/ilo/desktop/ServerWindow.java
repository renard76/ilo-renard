package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.tls.CertificatePin;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;

/**
 * Tableau de bord d'un serveur. Toute l'entrée/sortie réseau passe par {@link ServerBackend} (un thread de travail) ;
 * la fenêtre ne fait que dessiner. L'actualisation périodique s'arrête à la fermeture de la fenêtre.
 */
final class ServerWindow extends JFrame implements ServerContext, ServerBackend.Listener {
    private static final long serialVersionUID = 1L;
    private static final DateTimeFormatter HMS = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final Map<String, ServerWindow> OPEN = new HashMap<>();
    private static final List<CompletableFuture<Void>> CLOSING = new ArrayList<>();

    private final ServerProfile profile;
    private final ProfileStore store;
    private final ServerBackend backend;
    private final JTabbedPane tabs = new JTabbedPane();
    private final JLabel statusLabel = new JLabel(" ");
    private final List<DashboardPanel> panels = new ArrayList<>();
    private final List<Boolean> loaded = new ArrayList<>();
    private final MediaPanel media;
    private boolean prompting;

    /**
     * Ouvre (ou ramène au premier plan) le tableau de bord d'un profil : demande le mot de passe, fait épingler le
     * certificat s'il ne l'est pas encore. Thread Swing.
     */
    static void open(Component parent, ServerProfile profile, ProfileStore store) {
        ServerWindow existing = OPEN.get(profile.id);
        if (existing != null) {
            existing.setState(JFrame.NORMAL);
            existing.toFront();
            return;
        }
        if (profile.generation == null) {
            JOptionPane.showMessageDialog(parent, I18n.f("Génération du contrôleur non reconnue par cette version."),
                    profile.toString(), JOptionPane.ERROR_MESSAGE);
            return;
        }
        String password = SessionSecrets.get(profile.id);
        if (password == null) {
            password = PasswordPrompt.ask(parent, profile.toString(), profile.user, null);
            if (password == null) {
                return;
            }
            SessionSecrets.put(profile.id, password);
        }
        if (profile.generation.isIlo() && (profile.pinnedCertSha256 == null || profile.pinnedCertSha256.isEmpty())) {
            TrustDialogs.pinFirst(parent, profile, store, () -> open(parent, profile, store));
            return;
        }
        ServerWindow w = new ServerWindow(profile, store, profile.toServer(password));
        OPEN.put(profile.id, w);
        w.setVisible(true);
        w.backend.start(w);
    }

    /** Ferme les tableaux de bord et attend la libération de leurs médias avant de quitter. */
    static CompletableFuture<Void> closeAll() {
        List<CompletableFuture<Void>> pending = new ArrayList<>(CLOSING);
        for (ServerWindow window : List.copyOf(OPEN.values())) {
            window.dispose();
            pending.add(window.backend.closeAsync());
        }
        return CompletableFuture.allOf(pending.toArray(CompletableFuture<?>[]::new));
    }

    private ServerWindow(ServerProfile profile, ProfileStore store, IloServer server) {
        super(profile + " — iLO Renard");
        this.profile = profile.copy();
        this.store = store;
        Ui.decorate(this);
        this.backend = new ServerBackend(server);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        Generation g = server.generation;
        add(tab(I18n.f("Vue d'ensemble"), new OverviewPanel(this, server.host)));
        if (g.isIlo()) {
            add(tab(I18n.f("Santé"), new HealthPanel()));
        } else {
            add(tab(I18n.f("Capteurs"), new SensorsPanel()));
        }
        add(tab(I18n.f("Alimentation"), new PowerPanel(this)));
        add(tab(I18n.f("Journaux"), new LogsPanel(this)));
        if (g.isIlo()) {
            add(tab(I18n.f("Réseau"), new NetworkPanel(this)));
            add(tab(I18n.f("Démarrage"), new BootPanel(this)));
        }
        media = new MediaPanel(this, backend);
        add(tab(I18n.f("Média virtuel"), media));
        if (g.isIlo()) {
            add(tab(I18n.f("Explorateur RIBCL"), new ExplorerPanel(this)));
        }
        tabs.addChangeListener(e -> loadSelected(false));

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 7));
        Ui.section(bar);
        Ui.section(tabs);
        JButton refresh = new JButton(I18n.f("Actualiser"));
        Ui.flatButton(refresh);
        refresh.addActionListener(e -> {
            backend.setPaused(false);
            backend.refreshNow();
            loadSelected(true);
        });
        bar.add(refresh);
        if (g.isIlo() || !SessionFactory.hasPin(server)) {
            JButton console = new JButton(I18n.f("Console KVM…"));
            Ui.flatButton(console);
            console.addActionListener(e -> DesktopConsole.show(this, backend.server()));
            bar.add(console);
        }
        JButton password = new JButton(I18n.f("Mot de passe…"));
        Ui.flatButton(password);
        password.addActionListener(e -> askPassword(I18n.f("Saisir à nouveau le mot de passe.")));
        bar.add(password);
        bar.add(new JLabel(I18n.f("Actualisation automatique toutes les {0} s", backend.refreshSeconds())));

        JPanel south = new JPanel(new BorderLayout());
        south.add(Ui.padded(statusLabel, 4), BorderLayout.CENTER);
        getContentPane().add(bar, BorderLayout.NORTH);
        getContentPane().add(tabs, BorderLayout.CENTER);
        getContentPane().add(south, BorderLayout.SOUTH);
        setSize(980, 640);
        setLocationRelativeTo(null);
        status(I18n.f("Connexion à {0}…", server.host));
    }

    @Override
    public void dispose() {
        if (OPEN.remove(profile.id, this)) {
            media.dispose();
            CompletableFuture<Void> stopped = backend.closeAsync();
            CLOSING.add(stopped);
            stopped.whenComplete((unused, failure) -> Ui.edt(() -> CLOSING.remove(stopped)));
        }
        super.dispose();
    }

    private Tab tab(String title, DashboardPanel p) {
        return new Tab(title, p);
    }

    private void add(Tab h) {
        tabs.addTab(h.title, h.panel.component());
        panels.add(h.panel);
        loaded.add(Boolean.FALSE);
    }

    private static final class Tab {
        final String title;
        final DashboardPanel panel;

        Tab(String title, DashboardPanel panel) {
            this.title = title;
            this.panel = panel;
        }
    }

    private void loadSelected(boolean force) {
        int i = tabs.getSelectedIndex();
        if (i < 0 || (!force && loaded.get(i))) {
            return;
        }
        loaded.set(i, Boolean.TRUE);
        panels.get(i).load();
    }

    // ---- ServerBackend.Listener (thread de travail) ---------------------------------------------------

    @Override
    public void snapshot(Snapshot s) {
        SwingUtilities.invokeLater(() -> {
            for (DashboardPanel p : panels) {
                p.onSnapshot(s);
            }
            status(I18n.f("Dernière actualisation à {0} — toutes les {1} s", time(s.timeMillis), backend.refreshSeconds())
                    + (s.warnings.isEmpty() ? "" : " — " + s.warnings.get(0)));
        });
    }

    @Override
    public void failed(Throwable error, Snapshot last) {
        SwingUtilities.invokeLater(() -> fail(error));
    }

    // ---- ServerContext (thread Swing) ------------------------------------------------------------------

    @Override
    public String serverName() {
        return profile.toString();
    }

    @Override
    public Generation generation() {
        return profile.generation;
    }

    @Override
    public Component dialogParent() {
        return this;
    }

    @Override
    public Snapshot last() {
        return backend.last();
    }

    @Override
    public List<PowerHistory.Sample> history() {
        return backend.powerHistory();
    }

    @Override
    public <T> void io(IoCall<T> call, Consumer<T> ok, Consumer<Throwable> failed) {
        backend.submit(call, r -> SwingUtilities.invokeLater(() -> ok.accept(r)),
                t -> SwingUtilities.invokeLater(() -> failed.accept(t)));
    }

    @Override
    public <T> void direct(ServerBackend.ServerCall<T> call, Consumer<T> ok, Consumer<Throwable> failed) {
        backend.submitDirect(call, r -> SwingUtilities.invokeLater(() -> ok.accept(r)),
                t -> SwingUtilities.invokeLater(() -> failed.accept(t)));
    }

    @Override
    public void refresh() {
        backend.refreshNow();
    }

    @Override
    public void status(String text) {
        statusLabel.setText(text);
    }

    @Override
    public void fail(Throwable t) {
        CertificatePin.CertificateMismatchException m = Errors.mismatch(t);
        if (m != null) {
            certificateChanged(m.observed);
            return;
        }
        if (Errors.isAuthFailure(t)) {
            SessionSecrets.forget(profile.id);
            backend.setPaused(true); // pas de nouvelles tentatives avec un mauvais mot de passe (verrouillage du compte)
            askPassword(I18n.f("Identifiants refusés par l'iLO : {0}", Errors.describe(t)));
            return;
        }
        Snapshot last = backend.last();
        status(I18n.f("Erreur : {0}", Errors.describe(t))
                + (last == null ? "" : " — " + I18n.f("dernières données du {0} conservées", time(last.timeMillis))));
    }

    private void certificateChanged(String observed) {
        if (prompting) {
            return;
        }
        prompting = true;
        backend.setPaused(true);
        try {
            IloServer live = backend.server();
            if (TrustDialogs.acceptChange(this, profile, store, observed, live)) {
                backend.updatePin(observed);
                backend.setPaused(false);
                backend.refreshNow();
            } else {
                status(I18n.f("Certificat modifié et refusé : actualisation suspendue (Actualiser pour réessayer)."));
            }
        } finally {
            prompting = false;
        }
    }

    private void askPassword(String reason) {
        if (prompting) {
            return;
        }
        prompting = true;
        try {
            String pw = PasswordPrompt.ask(this, profile.toString(), profile.user, reason);
            if (pw != null) {
                SessionSecrets.put(profile.id, pw);
                backend.updatePassword(pw);
                backend.setPaused(false);
                backend.refreshNow();
            } else {
                status(I18n.f("Mot de passe absent : actualisation suspendue (Actualiser pour réessayer)."));
            }
        } finally {
            prompting = false;
        }
    }

    private static String time(long millis) {
        return HMS.format(LocalTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault()));
    }
}
