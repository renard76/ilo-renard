package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.kvm.ConsoleBusyException;
import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameSink;
import eu.lerenard.ilo.core.tls.CertificatePin;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Point;
import java.awt.Window;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import eu.lerenard.ilo.core.capture.AviMjpegWriter;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.prefs.Preferences;
import javax.imageio.ImageIO;
import javax.swing.JFileChooser;

/**
 * Console KVM d'un iLO 2, iLO 3 ou LO100 : image du serveur mise à l'échelle, clavier et souris relative.
 * Une seule console par serveur. Si elle est occupée, l'utilisateur choisit explicitement de la reprendre ou non.
 */
public final class DesktopConsole extends JDialog implements KeyTranslator.Listener {
    private static final long serialVersionUID = 1L;
    private static final Map<String, DesktopConsole> OPEN = new HashMap<>();
    private static final String LO100_WARNING =
            I18n.t("console.lo100.warning");

    /** Une connexion (session web + console) ; fermée dans l'ordre : console puis session. */
    private final class Conn implements FrameSink {
        volatile boolean cancelled;
        volatile IloSession session;
        volatile ConsoleSession console;

        private void update(Runnable event) {
            Ui.edt(() -> {
                if (!cancelled && conn == this) {
                    event.run();
                }
            });
        }

        @Override
        public void onConnected() {
            update(() -> {
                canvas.setMessage("");
                setState(I18n.t("console.state.connected"));
            });
        }

        @Override
        public synchronized void onResize(int w, int h) {
            if (!cancelled) {
                canvas.setVideoSize(w, h);
                update(() -> {
                    boolean video = w > 0 && h > 0;
                    resolution.setText(I18n.t("console.resolution", video ? w + " × " + h : I18n.t("console.video.none")));
                    if (!video) {
                        canvas.setMessage(I18n.t("console.video.no_signal_sleep"));
                    }
                    compensator.reset();
                });
            }
        }

        @Override
        public synchronized void onBlock(int x, int y, int w, int h, int[] argb) {
            if (!cancelled) {
                canvas.submitBlock(x, y, w, h, argb);
            }
        }

        @Override
        public void onStatus(String field, String text) {
            update(() -> {
                if (!java.util.Objects.equals(dvcStatus, text)) {
                    dvcStatus = text;
                    updateStatus();
                }
            });
        }

        @Override
        public void onSeized() {
            update(() -> {
                clearVideo(I18n.t("console.video.none"));
                setState(I18n.t("console.state.seized"));
                canvas.setMessage(state + I18n.t("console.state.takeover_reconnect"));
            });
        }

        @Override
        public void onClosed(String reasonOrNull) {
            update(() -> {
                clearVideo(I18n.t("console.video.none"));
                setState(reasonOrNull == null ? I18n.t("console.state.closed") : I18n.t("console.state.closed_reason", reasonOrNull));
                input.setTarget(null);
                canvas.setMessage(state + I18n.t("console.state.reconnect"));
            });
        }
    }

    /**
     * Ouvre la console du serveur {@code profile} (génération, adresse, identifiants, empreinte épinglée). Le mot de passe
     * absent est demandé ; une empreinte absente est montrée et doit être confirmée. À appeler depuis le thread Swing.
     */
    public static void show(Window owner, IloServer profile) {
        if (profile.generation == null) {
            JOptionPane.showMessageDialog(owner, I18n.t("console.generation_unknown"),
                    I18n.t("console.title"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        boolean lo100 = profile.generation == Generation.LO100;
        if (lo100 && SessionFactory.hasPin(profile)) {
            JOptionPane.showMessageDialog(owner,
                    I18n.f("Ce profil LO100 contient une empreinte TLS. Corriger le profil avant d’ouvrir la console en clair."),
                    I18n.f("Console"), JOptionPane.ERROR_MESSAGE);
            return;
        }
        String key = profile.id == null ? profile.host : profile.id;
        DesktopConsole existing = OPEN.get(key);
        if (existing != null) {
            existing.toFront();
            return;
        }
        if (lo100 && !ConfirmDialog.confirmOnce(owner, label(profile), I18n.f("Ouvrir la console LO100\n{0}", LO100_WARNING))) {
            return;
        }
        IloServer s = copy(profile);
        if (s.password == null || s.password.isEmpty()) {
            s.password = s.id == null ? null : SessionSecrets.get(s.id);
        }
        if (s.password == null || s.password.isEmpty()) {
            s.password = PasswordPrompt.ask(owner, label(s), s.user, null);
            if (s.password == null) {
                return;
            }
            SessionSecrets.put(s.id, s.password);
        }
        ProfileStore store = sharedStore();
        if (!lo100 && !SessionFactory.hasPin(s)) {
            ServerProfile p = ServerProfile.from(s);
            TrustDialogs.pinFirst(owner, p, store, () -> {
                s.pinnedCertSha256 = p.pinnedCertSha256;
                open(owner, s, p, store, key);
            });
            return;
        }
        ServerProfile p = store == null ? null : store.find(s.id);
        open(owner, s, p == null ? ServerProfile.from(s) : p, store, key);
    }

    private static void open(Window owner, IloServer s, ServerProfile p, ProfileStore store, String key) {
        DesktopConsole c = new DesktopConsole(owner, s, p, store, key);
        OPEN.put(key, c);
        c.setVisible(true);
        c.connect(ConsoleMode.NEW);
    }

    private static ProfileStore sharedStore() {
        try {
            return ProfileStore.shared();
        } catch (IOException e) {
            return null;
        }
    }

    private static IloServer copy(IloServer s) {
        IloServer c = new IloServer();
        c.id = s.id;
        c.name = s.name;
        c.host = s.host;
        c.user = s.user;
        c.password = s.password;
        c.pinnedCertSha256 = s.pinnedCertSha256;
        c.generation = s.generation;
        return c;
    }

    private static String label(IloServer s) {
        return s.name == null || s.name.isEmpty() ? s.host : s.name;
    }

    // ---- instance ---------------------------------------------------------------------------------------

    private final IloServer server;
    private final ServerProfile prefs;
    private final ProfileStore store;
    private final String key;
    private final ConsoleCanvas canvas = new ConsoleCanvas();
    private final ConsoleInput input = new ConsoleInput();
    private final KeyTranslator keys;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ilo-console-io");
        t.setDaemon(true);
        return t;
    });
    private final JLabel status = new JLabel(I18n.t("console.state.connecting"));
    private final JLabel resolution = new JLabel(I18n.t("console.resolution", I18n.t("console.state.waiting")));
    private final List<JToggleButton> stickyButtons = new ArrayList<>();
    private final StringBuilder unsupported = new StringBuilder();
    private final JLabel recordingStatus = new JLabel();
    private final Preferences capturePrefs = Preferences.userNodeForPackage(DesktopConsole.class);
    private ArrayBlockingQueue<BufferedImage> recordingFrames;
    private volatile boolean recording;
    private volatile boolean stopRecording;
    private long recordStarted;
    private Thread recordThread;
    private javax.swing.Timer recordSampler;
    private JButton recordButton;
    private Conn conn;
    private String state = I18n.t("console.state.connecting");
    private String dvcStatus;
    private volatile boolean invertY;
    private volatile boolean closed;
    private int lastX;
    private int lastY;
    private boolean inside;
    private final eu.lerenard.ilo.core.kvm.pointer.MouseCompensator compensator =
            new eu.lerenard.ilo.core.kvm.pointer.MouseCompensator();
    private volatile boolean absolute;
    private volatile boolean calibrating;
    private volatile boolean cancelCalibration;

    private DesktopConsole(Window owner, IloServer server, ServerProfile prefs, ProfileStore store, String key) {
        super(owner, I18n.f("Console — {0} ({1})", label(server), server.host), ModalityType.MODELESS);
        this.server = server;
        this.prefs = prefs;
        this.store = store;
        this.key = key;
        this.invertY = prefs.invertMouseY;
        compensator.setCalibration(eu.lerenard.ilo.core.kvm.pointer.MouseCalibration.parse(prefs.mouseCalibration));
        this.keys = new KeyTranslator(input, prefs.hostKeyboard(), server.generation == Generation.ILO3, this);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 3));
        bar.add(button(I18n.t("console.button.reconnect"), e -> reconnect()));
        bar.add(button(I18n.t("console.button.refresh"), e -> input.refresh()));
        JButton special = button(I18n.t("console.button.special"), null);
        special.addActionListener(e -> specialMenu().show(special, 0, special.getHeight()));
        bar.add(special);
        bar.add(button(I18n.t("console.button.ctrl_alt_del"), e -> input.ctrlAltDel()));
        bar.add(button(I18n.t("console.button.send_text"), e -> sendText()));
        bar.add(sticky("Ctrl", KeyTranslator.LEFT_CTRL));
        bar.add(sticky("Alt", KeyTranslator.LEFT_ALT));
        bar.add(sticky(I18n.t("console.mod.shift"), KeyTranslator.LEFT_SHIFT));
        bar.add(sticky("Win", KeyTranslator.LEFT_GUI));
        JComboBox<HostKeyboard> layout = new JComboBox<>(HostKeyboard.values());
        layout.setSelectedItem(prefs.hostKeyboard());
        layout.setFocusable(false);
        layout.setToolTipText(I18n.t("console.keyboard.tooltip"));
        layout.addActionListener(e -> {
            HostKeyboard k = (HostKeyboard) layout.getSelectedItem();
            keys.setLayout(k);
            prefs.keyboard = k.name();
            savePrefs();
            canvas.requestFocusInWindow();
        });
        bar.add(new JLabel(I18n.t("console.keyboard.label")));
        bar.add(layout);
        JButton mouseButton = button(I18n.f("Souris ▾"), null);
        mouseButton.setToolTipText(I18n.f("Aligner le pointeur, calibrer la vitesse, inverser l'axe vertical"));
        mouseButton.addActionListener(e -> mouseMenu().show(mouseButton, 0, mouseButton.getHeight()));
        bar.add(mouseButton);
        bar.add(button(I18n.t("console.capture"), e -> captureScreen()));
        bar.add(recordingStatus);
        recordSampler = new javax.swing.Timer(100, e -> sampleRecording());
        recordSampler.setRepeats(true);
        recordButton = button(I18n.t("console.record.start"), e -> toggleRecording());
        bar.add(recordButton);

        JPanel display = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 3));
        JComboBox<ConsoleCanvas.Zoom> zoom = new JComboBox<>(ConsoleCanvas.Zoom.values());
        zoom.setFocusable(false);
        zoom.setToolTipText(I18n.t("console.zoom.tooltip"));
        ConsoleCanvas.Zoom saved = ConsoleCanvas.Zoom.FIT;
        try {
            saved = ConsoleCanvas.Zoom.valueOf(prefs.zoom);
        } catch (IllegalArgumentException unknown) {
            // valeur inconnue : « Ajuster »
        }
        zoom.setSelectedItem(saved);
        canvas.setZoom(saved);
        zoom.addActionListener(e -> {
            ConsoleCanvas.Zoom z = (ConsoleCanvas.Zoom) zoom.getSelectedItem();
            canvas.setZoom(z);
            prefs.zoom = z.name();
            savePrefs();
            compensator.reset();
            canvas.requestFocusInWindow();
        });
        display.add(new JLabel(I18n.t("console.display")));
        display.add(zoom);
        display.add(resolution);
        display.add(button(I18n.t("console.resolution_help"), e -> showResolutionHelp()));
        JPanel north = new JPanel(new BorderLayout());
        north.add(bar, BorderLayout.CENTER);
        north.add(display, BorderLayout.SOUTH);
        getContentPane().add(north, BorderLayout.NORTH);
        JScrollPane viewport = new JScrollPane(canvas);
        viewport.setBorder(null);
        getContentPane().add(viewport, BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout());
        south.add(Ui.padded(status, 3), BorderLayout.CENTER);
        if (server.generation == Generation.LO100) {
            south.add(Ui.padded(new JLabel(LO100_WARNING), 3), BorderLayout.NORTH);
        }
        getContentPane().add(south, BorderLayout.SOUTH);
        pack();
        setMinimumSize(new Dimension(640, 420));
        setLocationRelativeTo(owner);

        canvas.addKeyListener(new KeyListener() {
            @Override
            public void keyTyped(KeyEvent e) {
                keys.keyTyped(e);
            }

            @Override
            public void keyPressed(KeyEvent e) {
                keys.keyPressed(e);
            }

            @Override
            public void keyReleased(KeyEvent e) {
                keys.keyReleased(e);
            }
        });
        canvas.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                keys.releaseAll(); // aucune touche ne doit rester enfoncée sur le serveur
            }
        });
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                rememberPointer(e);
                inside = true;
            }

            @Override
            public void mouseExited(MouseEvent e) {
                inside = false;
            }

            @Override
            public void mousePressed(MouseEvent e) {
                canvas.requestFocusInWindow();
                rememberPointer(e);
                if (absolute) {
                    moveAbsolute(e);
                }
                input.mouseButton(button(e), true);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                input.mouseButton(button(e), false);
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                move(e);
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                move(e);
            }
        };
        canvas.addMouseListener(mouse);
        canvas.addMouseMotionListener(mouse);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowDeactivated(WindowEvent e) {
                keys.releaseAll();
            }

            @Override
            public void windowClosed(WindowEvent e) {
                shutdown();
            }
        });
    }

    private File captureDirectory() {
        String prefKey = "directory:" + (server.id == null ? server.host : server.id);
        String saved = capturePrefs.get(prefKey, null);
        if (saved != null && new File(saved).isDirectory()) return new File(saved);
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(I18n.t("console.capture.directory"));
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return null;
        File selected = chooser.getSelectedFile();
        capturePrefs.put(prefKey, selected.getAbsolutePath());
        return selected;
    }

    private String timestampName(String extension) {
        String name = label(server).replaceAll("[^A-Za-z0-9._-]", "_");
        return name + "-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date())
                + "." + extension;
    }

    private void captureScreen() {
        BufferedImage image = canvas.snapshot();
        if (image == null) {
            JOptionPane.showMessageDialog(this, I18n.t("console.capture.none"), I18n.t("console.capture"),
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        File dir = captureDirectory();
        if (dir == null) return;
        try {
            File target = new File(dir, timestampName("png"));
            ImageIO.write(image, "png", target);
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new Transferable() {
                public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[] {DataFlavor.imageFlavor}; }
                public boolean isDataFlavorSupported(DataFlavor flavor) { return DataFlavor.imageFlavor.equals(flavor); }
                public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
                    if (!isDataFlavorSupported(flavor)) throw new UnsupportedFlavorException(flavor);
                    return image;
                }
            }, null);
            status.setText(I18n.t("console.capture.clipboard", target.getAbsolutePath()));
        } catch (IOException | RuntimeException e) {
            JOptionPane.showMessageDialog(this, I18n.t("console.capture.error", e.getMessage()),
                    I18n.t("console.capture"), JOptionPane.ERROR_MESSAGE);
        }
    }

    private void toggleRecording() {
        if (recording) {
            stopRecording = true;
            recordSampler.stop();
            recordingStatus.setText(I18n.t("console.record.finalizing"));
            recordButton.setEnabled(false);
            return;
        }
        File dir = captureDirectory();
        if (dir == null) return;
        File target = new File(dir, timestampName("avi"));
        recordingFrames = new ArrayBlockingQueue<>(2);
        stopRecording = false;
        recording = true;
        recordStarted = System.currentTimeMillis();
        recordButton.setText(I18n.t("console.record.stop"));
        recordThread = new Thread(() -> writeRecording(target), "ilo-console-record");
        recordThread.setDaemon(true);
        recordThread.start();
        recordSampler.start();
    }

    private void sampleRecording() {
        if (!recording) return;
        BufferedImage frame = canvas.snapshot();
        if (frame != null && !recordingFrames.offer(frame)) frame.flush();
        recordingStatus.setText("● REC " + ((System.currentTimeMillis() - recordStarted) / 1000) + " s");
    }

    private void writeRecording(File target) {
        try (AviMjpegWriter writer = new AviMjpegWriter(target, 1024L * 1024 * 1024, 60L * 60 * 1000)) {
            while (!stopRecording || !recordingFrames.isEmpty()) {
                BufferedImage frame = recordingFrames.poll(200, TimeUnit.MILLISECONDS);
                if (frame == null) continue;
                try {
                    ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
                    ImageIO.write(frame, "jpeg", jpeg);
                    if (!writer.addFrame(jpeg.toByteArray(), frame.getWidth(), frame.getHeight(),
                            System.currentTimeMillis() - recordStarted)) stopRecording = true;
                } finally { frame.flush(); }
            }
        } catch (Exception e) {
            SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this,
                    I18n.t("console.record.error", e.getMessage()), I18n.t("console.record.start"),
                    JOptionPane.ERROR_MESSAGE));
        } finally {
            recording = false;
            SwingUtilities.invokeLater(() -> {
                recordButton.setText(I18n.t("console.record.start"));
                recordButton.setEnabled(true);
                recordingStatus.setText("");
                if (target.isFile()) status.setText(I18n.t("console.record.finalized", target.getAbsolutePath()));
            });
        }
    }

    private JButton button(String text, java.awt.event.ActionListener l) {
        JButton b = new JButton(text);
        b.setFocusable(false); // le focus clavier reste sur l'image
        if (l != null) {
            b.addActionListener(l);
        }
        return b;
    }

    private void showResolutionHelp() {
        JOptionPane.showMessageDialog(this, I18n.t("console.resolution_help.text"),
                I18n.t("console.resolution.title"), JOptionPane.INFORMATION_MESSAGE);
        canvas.requestFocusInWindow();
    }

    private JToggleButton sticky(String text, int hid) {
        JToggleButton b = new JToggleButton(text);
        b.setFocusable(false);
        b.setToolTipText(I18n.t("console.sticky.tooltip"));
        b.addActionListener(e -> {
            keys.setSticky(hid, b.isSelected());
            canvas.requestFocusInWindow();
        });
        stickyButtons.add(b);
        return b;
    }

    private JPopupMenu specialMenu() {
        JPopupMenu m = new JPopupMenu();
        String[] names = {I18n.t("console.key.escape"), I18n.t("console.key.tab"), I18n.t("console.key.delete"),
            I18n.t("console.key.home"), I18n.t("console.key.end"), I18n.t("console.key.page_up"),
            I18n.t("console.key.page_down"), I18n.t("console.key.arrow_up"), I18n.t("console.key.arrow_down"),
            I18n.t("console.key.arrow_left"), I18n.t("console.key.arrow_right"),
            I18n.t("console.key.caps_lock"), I18n.t("console.key.print_screen")};
        int[] hids = {KeyTranslator.ESCAPE, KeyTranslator.TAB, KeyTranslator.DELETE, KeyTranslator.INSERT,
            KeyTranslator.HOME, KeyTranslator.END, KeyTranslator.PAGE_UP, KeyTranslator.PAGE_DOWN, KeyTranslator.UP,
            KeyTranslator.DOWN, KeyTranslator.LEFT, KeyTranslator.RIGHT, KeyTranslator.CAPS_LOCK,
            KeyTranslator.PRINT_SCREEN};
        for (int i = 0; i < names.length; i++) {
            final int hid = hids[i];
            JMenuItem it = new JMenuItem(names[i]);
            it.addActionListener(e -> {
                keys.tap(hid);
                canvas.requestFocusInWindow();
            });
            m.add(it);
        }
        JMenu f = new JMenu(I18n.t("console.key.function_range"));
        for (int i = 0; i < 12; i++) {
            final int hid = KeyTranslator.F1 + i;
            JMenuItem it = new JMenuItem("F" + (i + 1));
            it.addActionListener(e -> {
                keys.tap(hid);
                canvas.requestFocusInWindow();
            });
            f.add(it);
        }
        m.add(f);
        return m;
    }

    private void sendText() {
        JTextArea area = new JTextArea(6, 40);
        int r = JOptionPane.showConfirmDialog(this, new JScrollPane(area),
                I18n.t("console.send_text.title", keys.layout()), JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE);
        if (r == JOptionPane.OK_OPTION && !area.getText().isEmpty()) {
            unsupported.setLength(0);
            keys.typeText(area.getText());
            reportUnsupported();
        }
        canvas.requestFocusInWindow();
    }

    private void reportUnsupported() {
        if (unsupported.length() > 0) {
            status.setText(I18n.t("console.unsupported", keys.layout(), unsupported));
            unsupported.setLength(0);
        }
    }

    private void savePrefs() {
        if (store != null && store.find(prefs.id) != null) {
            try {
                store.put(prefs);
            } catch (IOException e) {
                status.setText(I18n.t("console.prefs.error", e.getMessage()));
            }
        }
    }

    // ---- souris -----------------------------------------------------------------------------------------

    private static int button(MouseEvent e) {
        return SwingUtilities.isRightMouseButton(e) ? 2 : SwingUtilities.isMiddleMouseButton(e) ? 3 : 1;
    }

    // Coordonnées dans le viewport : le défilement ne génère pas un mouvement de la souris distante.
    private void rememberPointer(MouseEvent e) {
        lastX = e.getX() + canvas.getX();
        lastY = e.getY() + canvas.getY();
    }

    private void move(MouseEvent e) {
        if (!inside) {
            rememberPointer(e);
            inside = true;
            return;
        }
        if (calibrating) {
            rememberPointer(e);
            return;
        }
        if (absolute) {
            rememberPointer(e);
            moveAbsolute(e);
            return;
        }
        double s = canvas.scale();
        double dx = (e.getX() + canvas.getX() - lastX) / s;
        double dy = (e.getY() + canvas.getY() - lastY) / s;
        rememberPointer(e);
        sendMove(dx, dy);
    }

    /** Mode absolu si le contrôleur le permet et que le profil ne l'a pas désactivé ; annoncé au contrôleur. */
    private void applyMouseMode() {
        boolean wanted = !prefs.mouseRelative && input.supportsAbsoluteMouse();
        absolute = wanted;
        if (input.supportsAbsoluteMouse()) {
            input.setAbsoluteMouse(wanted);
        }
    }

    private void moveAbsolute(MouseEvent e) {
        if (canvas.remoteSize() == null) {
            return;
        }
        Point p = canvas.toRemote(e.getX(), e.getY());
        input.mouseMoveTo(p.x, p.y);
    }

    /** Déplacement voulu à l'écran distant, en pixels ; la courbe mesurée de l'hôte (si elle existe) est compensée. */
    private void sendMove(double dx, double dy) {
        boolean calibrated = !compensator.calibration().isIdentity();
        java.util.List<int[]> events = compensator.plan(dx, dy);
        if (calibrated) {
            java.util.List<int[]> sent = new java.util.ArrayList<>(events.size());
            for (int[] event : events) {
                sent.add(new int[] {event[0], invertY ? -event[1] : event[1]});
            }
            input.mouseMoveBurst(sent);
        } else {
            for (int[] event : events) {
                input.mouseMove(event[0], invertY ? -event[1] : event[1]);
            }
        }
    }

    private JPopupMenu mouseMenu() {
        JPopupMenu menu = new JPopupMenu();
        JCheckBoxMenuItem absoluteItem = new JCheckBoxMenuItem(
                I18n.f("Souris absolue (le pointeur distant suit exactement le pointeur local)"), absolute);
        absoluteItem.setEnabled(input.supportsAbsoluteMouse());
        absoluteItem.setToolTipText(input.supportsAbsoluteMouse()
                ? I18n.f("Décochez si l'hôte ne suit pas le pointeur (BIOS, système sans pilote de souris absolue).")
                : I18n.f("Non disponible pour ce contrôleur : souris relative uniquement."));
        absoluteItem.addActionListener(e -> {
            prefs.mouseRelative = !absoluteItem.isSelected();
            savePrefs();
            applyMouseMode();
            canvas.requestFocusInWindow();
        });
        menu.add(absoluteItem);
        menu.addSeparator();
        JMenuItem align = new JMenuItem(I18n.t("console.align_mouse"));
        align.setEnabled(!absolute);
        align.addActionListener(e -> alignMouse());
        menu.add(align);
        JMenuItem calibrate = new JMenuItem(calibrating ? I18n.f("Annuler le calibrage") : I18n.f("Calibrer la vitesse du pointeur…"));
        calibrate.addActionListener(e -> calibrateMouse());
        menu.add(calibrate);
        JMenuItem forget = new JMenuItem(I18n.f("Oublier le calibrage"));
        forget.setEnabled(!compensator.calibration().isIdentity());
        forget.addActionListener(e -> {
            compensator.setCalibration(null);
            prefs.mouseCalibration = "";
            savePrefs();
        });
        menu.add(forget);
        menu.addSeparator();
        JCheckBoxMenuItem invert = new JCheckBoxMenuItem(I18n.t("console.invert_y"), invertY);
        invert.setToolTipText(I18n.t("console.invert_y.tooltip"));
        invert.addActionListener(e -> {
            invertY = invert.isSelected();
            prefs.invertMouseY = invertY;
            savePrefs();
            canvas.requestFocusInWindow();
        });
        menu.add(invert);
        return menu;
    }

    /** Mesure l'accélération de l'hôte (pointeur visible dans la vidéo requis) puis réaligne le pointeur. */
    private void calibrateMouse() {
        if (calibrating) {
            cancelCalibration = true;
            return;
        }
        if (canvas.remoteSize() == null) {
            JOptionPane.showMessageDialog(this, I18n.f("Aucune image distante : connectez la console d'abord."),
                    I18n.f("Calibrage"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        int answer = JOptionPane.showConfirmDialog(this,
                I18n.f("Le calibrage déplace le pointeur distant pendant environ 40 secondes : ne touchez pas à la souris. Le pointeur de l'hôte doit être visible dans l'image. Continuer ?"),
                I18n.f("Calibrage"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) {
            return;
        }
        calibrating = true;
        cancelCalibration = false;
        ConsoleSession exact = new ExactMoveSession(input);
        eu.lerenard.ilo.core.kvm.pointer.PixelSource screen = new eu.lerenard.ilo.core.kvm.pointer.PixelSource() {
            @Override public int width() { Dimension d = canvas.remoteSize(); return d == null ? 0 : d.width; }
            @Override public int height() { Dimension d = canvas.remoteSize(); return d == null ? 0 : d.height; }
            @Override public boolean copyPixels(int[] dst) { return canvas.copyRemotePixels(dst); }
        };
        Thread worker = new Thread(() -> {
            String message;
            try {
                eu.lerenard.ilo.core.kvm.pointer.MouseCalibration cal = new eu.lerenard.ilo.core.kvm.pointer.MouseCalibrator()
                        .calibrate(exact, screen,
                                percent -> SwingUtilities.invokeLater(() -> setState(I18n.f("Calibrage de la souris… {0} %", percent))),
                                () -> cancelCalibration || closed);
                compensator.setCalibration(cal);
                prefs.mouseCalibration = cal.serialize();
                savePrefs();
                message = I18n.f("Souris calibrée : le pointeur distant suit maintenant le pointeur local.");
            } catch (eu.lerenard.ilo.core.kvm.pointer.MouseCalibrator.CalibrationException failure) {
                message = failure.getMessage();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } finally {
                calibrating = false;
            }
            String text = message;
            SwingUtilities.invokeLater(() -> {
                if (closed) {
                    return;
                }
                alignMouse();
                JOptionPane.showMessageDialog(this, text, I18n.f("Calibrage"), JOptionPane.INFORMATION_MESSAGE);
            });
        }, "ilo-mouse-calibration");
        worker.setDaemon(true);
        worker.start();
    }

    /** Envoie les déplacements tels quels (sans regroupement) et ignore le reste : sert au calibrage. */
    private static final class ExactMoveSession implements ConsoleSession {
        private final ConsoleInput input;

        ExactMoveSession(ConsoleInput input) {
            this.input = input;
        }

        @Override public void mouseMove(int dx, int dy) { input.mouseMoveExact(dx, dy); }
        @Override public void keyDown(int hidUsage) { }
        @Override public void keyUp(int hidUsage) { }
        @Override public void releaseAllKeys() { }
        @Override public void typeText(String text) { }
        @Override public void mouseButton(int button, boolean down) { }
        @Override public void ctrlAltDel() { }
        @Override public void refresh() { }
        @Override public boolean isOpen() { return input.isOpen(); }
        @Override public void close() { }
    }

    /** Pointeur distant ramené au coin haut-gauche, puis placé sous le pointeur local (souris relative sans retour de position). */
    private void alignMouse() {
        Dimension d = canvas.remoteSize();
        if (d == null) {
            return;
        }
        Point target = canvas.toRemote(lastX - canvas.getX(), lastY - canvas.getY());
        int steps = Math.max(d.width, d.height) / 500 + 2;
        java.util.List<int[]> homing = new java.util.ArrayList<>();
        for (int i = 0; i < steps; i++) {
            homing.add(new int[] {-1000, -1000});
        }
        input.mouseMoveBurst(homing);
        compensator.reset();
        sendMove(target.x, target.y);
        canvas.requestFocusInWindow();
    }

    // ---- connexion --------------------------------------------------------------------------------------

    private void connect(ConsoleMode mode) {
        if (closed) {
            return;
        }
        final Conn c = new Conn();
        conn = c;
        setState(I18n.t("console.state.connecting_to", server.host));
        canvas.setMessage(state);
        io.execute(() -> openConsole(c, mode));
    }

    private void reconnect() {
        if (conn != null) {
            closeConn(conn);
        }
        connect(ConsoleMode.NEW);
    }

    /** Thread E/S. */
    private void openConsole(Conn c, ConsoleMode mode) {
        try {
            IloSession session = SessionFactory.DEFAULT.open(server);
            c.session = session;
            if (c.cancelled) {
                return;
            }
            ConsoleSession cs = session.openConsole(c, mode);
            c.console = cs;
            Ui.edt(() -> {
                if (!c.cancelled && conn == c) {
                    input.setTarget(cs);
                    applyMouseMode();
                    canvas.requestFocusInWindow();
                    updateStatus();
                } 
            });
        } catch (ConsoleBusyException e) {
            Ui.edt(() -> {
                if (!c.cancelled) {
                    closeConn(c);
                    showBusy(e);
                }
            });
        } catch (Throwable e) {
            Ui.edt(() -> {
                if (!c.cancelled) {
                    closeConn(c);
                    handleFailure(e);
                }
            });
        }
        // la fermeture après erreur ou annulation est faite par closeConn (planifiée après cette tâche)
    }

    private void handleFailure(Throwable e) {
        CertificatePin.CertificateMismatchException m = Errors.mismatch(e);
        if (m != null) {
            if (TrustDialogs.acceptChange(this, prefs, store, m.observed, server)) {
                connect(ConsoleMode.NEW);
                return;
            }
            setState(I18n.t("console.state.certificate_rejected"));
        } else if (Errors.isAuthFailure(e)) {
            SessionSecrets.forget(server.id);
            String pw = PasswordPrompt.ask(this, label(server), server.user,
                    I18n.t("console.auth.rejected", Errors.describe(e)));
            if (pw != null) {
                server.password = pw;
                SessionSecrets.put(server.id, pw);
                connect(ConsoleMode.NEW);
                return;
            }
            setState(I18n.t("console.auth.rejected_short"));
        } else {
            setState(I18n.t("console.state.failure", Errors.describe(e)));
        }
        canvas.setMessage(state + I18n.t("console.state.retry"));
    }

    /** Console occupée : jamais de prise de contrôle automatique, l'utilisateur choisit. */
    private void showBusy(ConsoleBusyException e) {
        setState(I18n.t("console.state.busy"));
        List<String> options = new ArrayList<>();
        options.add(I18n.t("console.busy.take"));
        if (e.canShare()) {
            options.add(I18n.t("console.busy.share"));
        }
        options.add(I18n.t("console.busy.cancel"));
        int r = JOptionPane.showOptionDialog(this,
                I18n.t("console.busy.message", label(server)),
                I18n.t("console.busy.title"), JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null,
                options.toArray(), options.get(options.size() - 1));
        if (r == 0) {
            connect(ConsoleMode.SEIZE);
        } else if (r == 1 && e.canShare()) {
            connect(ConsoleMode.SHARE);
        } else {
            canvas.setMessage(I18n.t("console.busy.retry"));
        }
    }

    /** Thread Swing : ferme la console puis la session web sur le thread E/S. */
    private void closeConn(Conn c) {
        synchronized (c) {
            c.cancelled = true;
        }
        if (conn == c) {
            keys.releaseAll();
            input.setTarget(null);
            conn = null;
        }
        try {
            io.execute(() -> {
                ConsoleSession cs = c.console;
                if (cs != null) {
                    cs.close();
                }
                IloSession s = c.session;
                if (s != null) {
                    s.close(); // déconnexion web
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException alreadyShutDown) {
            // la fermeture de la fenêtre a déjà planifié la libération
        }
    }

    private void shutdown() {
        if (closed) {
            return;
        }
        closed = true;
        OPEN.remove(key);
        if (recording) {
            stopRecording = true;
            recordSampler.stop();
        }
        canvas.stop();
        Conn c = conn;
        if (c != null) {
            closeConn(c);
        }
        input.shutdown();
        io.shutdown(); // termine après la libération de la console et de la session web
    }

    // ---- affichage --------------------------------------------------------------------------------------

    private void setState(String s) {
        state = s;
        updateStatus();
    }

    private void clearVideo(String signal) {
        canvas.setVideoSize(0, 0);
        resolution.setText(I18n.t("console.resolution", signal));
        dvcStatus = null;
        compensator.reset();
    }

    private void updateStatus() {
        status.setText(dvcStatus == null || dvcStatus.isEmpty() ? state : state + " · " + dvcStatus);
    }

    // ---- KeyTranslator.Listener (thread Swing) ----------------------------------------------------------

    @Override
    public void stickyReleased() {
        for (JToggleButton b : stickyButtons) {
            b.setSelected(false);
        }
    }

    @Override
    public void unsupported(int codePoint) {
        String c = new String(Character.toChars(codePoint));
        if (unsupported.indexOf(c) < 0) {
            unsupported.append(c);
        }
        status.setText(I18n.t("console.unsupported.character", c, keys.layout()));
    }
}
