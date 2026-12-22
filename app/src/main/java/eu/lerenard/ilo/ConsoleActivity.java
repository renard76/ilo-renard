package eu.lerenard.ilo;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Environment;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import eu.lerenard.ilo.core.capture.AviMjpegWriter;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.kvm.ConsoleBusyException;
import eu.lerenard.ilo.core.kvm.ConsoleMode;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import eu.lerenard.ilo.core.kvm.FrameBuffer;
import eu.lerenard.ilo.core.kvm.FrameSink;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Console distante. La connexion est ouverte à la création de l'écran, fermée (avec le logout web)
 * dès qu'il quitte le premier plan, et rouverte uniquement par le bouton « Reconnecter ». Tout
 * accès réseau (connexion, frappes, souris, fermeture) passe par un unique thread d'entrée-sortie.
 */
public class ConsoleActivity extends Activity implements ConsoleView.Listener {
    private static final String TAG = "ConsoleActivity";

    /** Une connexion : session iLO et console, avec son tampon d'image. */
    private final class Conn {
        final FrameBuffer buffer;
        IloSession session;
        volatile ConsoleSession console;
        volatile boolean cancelled;

        Conn() {
            buffer = new FrameBuffer(new Sink(this));
        }
    }

    private final class Sink implements FrameSink {
        private final Conn conn;

        Sink(Conn c) {
            conn = c;
        }

        private void ui(Runnable r) {
            runOnUiThread(() -> {
                if (!conn.cancelled && !isDestroyed()) {
                    r.run();
                }
            });
        }

        @Override
        public void onConnected() {
            ui(() -> {
                state = getString(R.string.core_console_connected);
                updateStatus();
                if (server.generation == Generation.ILO3 && !keyboardHintShown) {
                    keyboardHintShown = true;
                    Toast.makeText(ConsoleActivity.this, R.string.console_ilo3_keyboard_hint, Toast.LENGTH_LONG).show();
                }
            });
        }

        @Override
        public void onResize(int width, int height) {
            ui(() -> {
                resolution = width > 0 && height > 0 ? width + "×" + height : null;
                view.setMessage(resolution == null ? getString(R.string.core_console_no_signal) : "");
                view.invalidateFrame();
                updateStatus();
            });
        }

        @Override
        public void onBlock(int x, int y, int w, int h, int[] argb) {
            // Les blocs sont appliqués par le FrameBuffer.
        }

        @Override
        public void onStatus(String field, String text) {
            ui(() -> {
                // L’iLO 2 signale déjà l’absence vidéo par une taille 0×0.
                // « No Video » n’est pas toujours suivi d’un message qui l’efface.
                if (text == null || text.isEmpty() || ("text".equals(field) && "No Video".equals(text))) {
                    fields.remove(field);
                } else {
                    fields.put(field, text);
                }
                updateStatus();
            });
        }

        @Override
        public void onSeized() {
            ui(() -> {
                closeConn(conn);
                state = getString(R.string.core_console_seized);
                updateStatus();
            });
        }

        @Override
        public void onClosed(String reasonOrNull) {
            ui(() -> {
                closeConn(conn);
                state = reasonOrNull == null ? getString(R.string.core_console_closed)
                        : getString(R.string.core_console_closed_reason, reasonOrNull);
                updateStatus();
            });
        }
    }

    private String serverId;
    private IloServer server;
    private ConsoleView view;
    private TextView status;
    private View keysScroll;
    private ConsoleKeyboardLayout keyboardLayout;
    private Button keyboardButton;
    private Button layoutButton;
    private Button keysButton;
    private Button textButton;
    private final Handler captureHandler = new Handler(Looper.getMainLooper());
    private Button recordButton;
    private TextView recordStatus;
    private RecordJob recording;
    private final Runnable sampleCapture = new Runnable() {
        @Override public void run() {
            RecordJob job = recording;
            if (job == null) return;
            Bitmap frame = view.snapshotCurrentBitmap();
            if (frame != null && !job.frames.offer(frame)) frame.recycle();
            recordStatus.setText(getString(R.string.capture_recording,
                    (System.currentTimeMillis() - job.started) / 1000));
            captureHandler.postDelayed(this, 100);
        }
    };

    private final class RecordJob implements Runnable {
        final ArrayBlockingQueue<Bitmap> frames = new ArrayBlockingQueue<>(2);
        final long started = System.currentTimeMillis();
        volatile boolean stopping;
        File file;
        @Override public void run() {
            Uri published = null;
            try {
                file = File.createTempFile("ilo-record-", ".avi", getCacheDir());
                try (AviMjpegWriter writer = new AviMjpegWriter(file, 512L * 1024 * 1024, 60L * 60 * 1000)) {
                    while (!stopping || !frames.isEmpty()) {
                        Bitmap frame = frames.poll(200, TimeUnit.MILLISECONDS);
                        if (frame == null) continue;
                        try {
                            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
                            frame.compress(Bitmap.CompressFormat.JPEG, 80, jpeg);
                            if (!writer.addFrame(jpeg.toByteArray(), frame.getWidth(), frame.getHeight(),
                                    System.currentTimeMillis() - started)) stopping = true;
                        } finally { frame.recycle(); }
                    }
                }
                published = publishVideo(file);
            } catch (Exception e) {
                Log.w(TAG, "Enregistrement de la console", e);
            } finally {
                if (file != null) file.delete();
                Uri result = published;
                runOnUiThread(() -> {
                    if (recording == this) recording = null;
                    if (recordButton != null) recordButton.setText(R.string.capture_record_start);
                    if (recordStatus != null) recordStatus.setText("");
                    if (result != null) Toast.makeText(ConsoleActivity.this,
                            getString(R.string.capture_saved, result.toString()), Toast.LENGTH_LONG).show();
                    else Toast.makeText(ConsoleActivity.this, R.string.capture_failed, Toast.LENGTH_LONG).show();
                });
            }
        }
    }
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ilo-console-io");
        t.setDaemon(true);
        return t;
    });

    private Conn conn;
    private boolean keyboardHintShown;
    private ConsoleSession active;
    private String state;
    private String resolution;
    private String power;
    private final Map<String, String> fields = new LinkedHashMap<>();
    /** Modificateurs persistants (Ctrl, Alt, Maj, Win) enfoncés, relâchés après la touche suivante. */
    private final Set<Integer> sticky = new LinkedHashSet<>();
    private final Map<Integer, Button> stickyButtons = new LinkedHashMap<>();
    private int physicalShift;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        serverId = getIntent().getStringExtra("server_id");
        server = IloApp.get().server(serverId);
        if (server == null) {
            finish();
            return;
        }
        keyboardLayout = getPreferences(MODE_PRIVATE).getBoolean(serverId, false)
                ? ConsoleKeyboardLayout.AZERTY : ConsoleKeyboardLayout.QWERTY;
        setContentView(R.layout.core_console);
        setTitle(server.name);
        if (getActionBar() != null) {
            getActionBar().hide();
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view = findViewById(R.id.core_console_view);
        status = findViewById(R.id.core_console_status);
        keysScroll = findViewById(R.id.core_console_keys_scroll);
        view.setListener(this);
        loadMouseCalibration();
        buildActions((LinearLayout) findViewById(R.id.core_console_actions));
        buildKeys((LinearLayout) findViewById(R.id.core_console_keys));
        view.setDisplayScale(DISPLAY_SCALES[savedDisplayChoice()]);
        view.requestFocus();
        if (server.generation == Generation.LO100) {
            updateStatus();
            new AlertDialog.Builder(this)
                    .setTitle(R.string.lo100_console_cleartext_title)
                    .setMessage(R.string.lo100_console_cleartext_message)
                    .setPositiveButton(R.string.lo100_console_connect, (d, w) -> connect(ConsoleMode.NEW))
                    .setNegativeButton(R.string.core_cancel, (d, w) -> finish())
                    .setOnCancelListener(d -> finish())
                    .show();
        } else {
            connect(ConsoleMode.NEW);
        }
    }

    @Override
    protected void onPause() {
        if (view != null) {
            view.releaseDrag();
        }
        releaseAll();
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (recording != null) {
            recording.stopping = true;
            captureHandler.removeCallbacks(sampleCapture);
        }
        if (conn != null) {
            closeConn(conn);
            state = getString(R.string.core_console_left);
            updateStatus();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (conn != null) {
            closeConn(conn);
        }
        io.shutdown();
        super.onDestroy();
    }

    // --- Connexion ---

    private void connect(ConsoleMode mode) {
        if (conn != null) {
            return;
        }
        final Conn c = new Conn();
        conn = c;
        fields.clear();
        resolution = null;
        power = null;
        state = getString(R.string.core_console_connecting);
        view.setFrameBuffer(c.buffer);
        view.setMessage(getString(R.string.core_console_no_signal));
        updateStatus();
        io.execute(() -> openConsole(c, mode));
    }

    /** Thread E/S. */
    private void openConsole(final Conn c, ConsoleMode mode) {
        IloSession session = null;
        try {
            session = IloApp.get().openSession(serverId);
            c.session = session;
            if (session.generation().isIlo()) {
                try {
                    final String p = CoreRibcl.hostPower(session);
                    runOnUiThread(() -> {
                        if (!c.cancelled) {
                            power = p;
                            updateStatus();
                        }
                    });
                } catch (Exception e) {
                    Log.w(TAG, "Host power state unavailable", e);
                }
            }
            if (c.cancelled) {
                return;
            }
            ConsoleSession cs = session.openConsole(c.buffer, mode);
            c.console = cs;
            runOnUiThread(() -> {
                if (!c.cancelled) {
                    active = cs;
                    applyMouseMode(cs);
                    updateStatus();
                }
            });
        } catch (ConsoleBusyException e) {
            runOnUiThread(() -> {
                if (!c.cancelled && !isDestroyed()) {
                    closeConn(c);
                    showBusy(e);
                }
            });
        } catch (Exception e) {
            final String msg = IloApp.get().describeError(e);
            runOnUiThread(() -> {
                if (!c.cancelled && !isDestroyed()) {
                    closeConn(c);
                    state = getString(R.string.core_console_failed, msg);
                    updateStatus();
                }
            });
        }
        // En cas d'erreur ou d'annulation, la fermeture de la session est faite par closeConn()
        // (planifiée après cette tâche sur le même thread).
    }

    /** Thread UI : ferme la console puis la session (logout web) sur le thread E/S. */
    private void closeConn(final Conn c) {
        c.cancelled = true;
        if (conn == c) {
            releaseAll();
            conn = null;
            active = null;
        }
        io.execute(() -> {
            ConsoleSession cs = c.console;
            if (cs != null) {
                try {
                    cs.close();
                } catch (RuntimeException e) {
                    Log.w(TAG, "Fermeture de la console", e);
                }
            }
            IloSession s = c.session;
            if (s != null) {
                try {
                    s.close();
                } catch (RuntimeException e) {
                    Log.w(TAG, "Fermeture de la session", e);
                }
            }
        });
    }

    private void reconnect() {
        if (conn != null) {
            closeConn(conn);
        }
        connect(ConsoleMode.NEW);
    }

    private void showBusy(ConsoleBusyException e) {
        state = getString(R.string.core_console_busy);
        updateStatus();
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(R.string.core_console_busy_title)
                .setMessage(R.string.core_console_busy_message)
                .setPositiveButton(R.string.core_console_seize, (d, w) -> connect(ConsoleMode.SEIZE))
                .setNegativeButton(R.string.core_cancel, null);
        if (e.canShare()) {
            b.setNeutralButton(R.string.core_console_share, (d, w) -> connect(ConsoleMode.SHARE));
        }
        b.show();
    }

    private void updateStatus() {
        StringBuilder sb = new StringBuilder(state == null ? "" : state);
        if (resolution != null) {
            sb.append(" · ").append(resolution);
        }
        if (power != null) {
            sb.append(" · ").append(getString(R.string.core_console_power, power));
        }
        for (Map.Entry<String, String> f : fields.entrySet()) {
            sb.append(" · ").append(f.getKey()).append(" : ").append(f.getValue());
        }
        status.setText(sb);
        boolean interactive = active != null && active.isOpen();
        keyboardButton.setEnabled(interactive);
        keysButton.setEnabled(interactive);
        textButton.setEnabled(interactive);
    }

    // --- Envoi vers la console ---

    private void send(Consumer<ConsoleSession> action) {
        final ConsoleSession c = active;
        if (c == null) {
            return;
        }
        io.execute(() -> {
            try {
                if (c.isOpen()) {
                    action.accept(c);
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "Console input failed", e);
            }
        });
    }

    private void releaseAll() {
        physicalShift = 0;
        sticky.clear();
        for (Button b : stickyButtons.values()) {
            b.setSelected(false);
        }
        send(ConsoleSession::releaseAllKeys);
    }

    /** Frappe complète d'une touche non modificatrice, puis relâche les modificateurs persistants. */
    private void tap(final int hid) {
        send(c -> {
            c.keyDown(hid);
            c.keyUp(hid);
        });
        releaseSticky();
    }

    private void releaseSticky() {
        if (sticky.isEmpty()) {
            return;
        }
        final int[] mods = new int[sticky.size()];
        int i = 0;
        for (int m : sticky) {
            mods[i++] = m;
            stickyButtons.get(m).setSelected(false);
        }
        sticky.clear();
        send(c -> {
            for (int m : mods) {
                c.keyUp(m);
            }
        });
    }

    private void toggleSticky(final int hid) {
        final boolean on = sticky.add(hid);
        if (!on) {
            sticky.remove(hid);
        }
        stickyButtons.get(hid).setSelected(on);
        send(c -> {
            if (on) {
                c.keyDown(hid);
            } else {
                c.keyUp(hid);
            }
        });
    }

    private boolean extendedKeyboard() {
        return server.generation == Generation.ILO3 || server.generation == Generation.LO100;
    }

    private void typeText(String text) {
        ConsoleKeyboardLayout layout = keyboardLayout;
        boolean extended = extendedKeyboard();
        if (!layout.supports(text, extended)) {
            Toast.makeText(this, R.string.console_layout_unsupported, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!sticky.isEmpty() && text.length() == 1) {
            tap(layout.stroke(text.charAt(0), extended) & 0xff);
            return;
        }
        releaseSticky();
        int heldShift = physicalShift;
        send(c -> {
            // Le caractère Android inclut déjà Maj. Le clavier distant doit recevoir la
            // combinaison de sa propre disposition, puis retrouver ses touches maintenues.
            if ((heldShift & 1) != 0) c.keyUp(CoreHidKeys.LEFT_SHIFT);
            if ((heldShift & 2) != 0) c.keyUp(CoreHidKeys.RIGHT_SHIFT);
            for (int i = 0; i < text.length() && c.isOpen(); i++) {
                char ch = text.charAt(i);
                if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    continue;
                }
                int stroke = layout.stroke(ch, extended);
                int mod = (stroke & ConsoleKeyboardLayout.SHIFT) != 0 ? CoreHidKeys.LEFT_SHIFT
                        : (stroke & ConsoleKeyboardLayout.ALT_GR) != 0 ? CoreHidKeys.RIGHT_ALT : 0;
                if (mod != 0) c.keyDown(mod);
                c.keyDown(stroke & 0xff);
                c.keyUp(stroke & 0xff);
                if (mod != 0) c.keyUp(mod);
            }
            if ((heldShift & 1) != 0) c.keyDown(CoreHidKeys.LEFT_SHIFT);
            if ((heldShift & 2) != 0) c.keyDown(CoreHidKeys.RIGHT_SHIFT);
        });
    }

    // --- ConsoleView.Listener ---

    @Override
    public void onMouseMove(final int dx, final int dy) {
        send(c -> c.mouseMove(dx, dy));
    }

    @Override
    public void onMouseMoveTo(final int x, final int y) {
        send(c -> c.mouseMoveTo(x, y));
    }

    @Override
    public void onMouseButton(final int button, final boolean down) {
        send(c -> c.mouseButton(button, down));
    }

    @Override
    public void onText(String text) {
        typeText(text);
    }

    @Override
    public boolean onKey(int keyCode, KeyEvent event, boolean down) {
        int ch = event.getUnicodeChar();
        if (!event.isCtrlPressed() && !event.isAltPressed() && !event.isMetaPressed()
                && ch >= ' ' && !Character.isISOControl(ch)) {
            if (down) {
                typeText(new String(Character.toChars(ch)));
            }
            return true;
        }
        int hid = CoreHidKeys.fromKeyCode(keyCode);
        int baseChar = event.getUnicodeChar(0);
        if (keyboardLayout == ConsoleKeyboardLayout.AZERTY && Character.isLetter(baseChar)) {
            int mapped = keyboardLayout.stroke(Character.toLowerCase(baseChar), extendedKeyboard());
            if (mapped != 0) {
                hid = mapped & 0xff;
            }
        }
        if (hid == 0) {
            if (down && event.getAction() == KeyEvent.ACTION_DOWN) {
                if (ch > 0 && !Character.isISOControl(ch)) {
                    typeText(new String(Character.toChars(ch)));
                    return true;
                }
            }
            return false;
        }
        if (CoreHidKeys.isModifier(hid)) {
            final int m = hid;
            int shift = m == CoreHidKeys.LEFT_SHIFT ? 1 : m == CoreHidKeys.RIGHT_SHIFT ? 2 : 0;
            physicalShift = down ? physicalShift | shift : physicalShift & ~shift;
            send(c -> {
                if (down) {
                    c.keyDown(m);
                } else {
                    c.keyUp(m);
                }
            });
            return true;
        }
        if (down) {
            if (event.getRepeatCount() == 0) {
                final int k = hid;
                send(c -> c.keyDown(k));
            }
        } else {
            final int k = hid;
            send(c -> c.keyUp(k));
            releaseSticky();
        }
        return true;
    }

    // --- Barres de boutons ---

    private Button addButton(LinearLayout row, String label, View.OnClickListener l) {
        Button b = new Button(this, null, 0, R.style.CoreKeyButton);
        b.setText(label);
        b.setFocusable(false);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = CoreUi.dp(this, 4);
        row.addView(b, lp);
        return b;
    }

    private void buildActions(LinearLayout row) {
        addButton(row, getString(R.string.core_console_reconnect), v -> reconnect());
        keyboardButton = addButton(row, getString(R.string.core_console_keyboard), v -> toggleKeyboard());
        layoutButton = addButton(row, getString(layoutLabel()), v -> chooseLayout());
        keysButton = addButton(row, getString(R.string.core_console_keys), v ->
                keysScroll.setVisibility(keysScroll.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        textButton = addButton(row, getString(R.string.core_console_send_text), v -> askText());
        addButton(row, getString(R.string.core_console_refresh), v -> send(ConsoleSession::refresh));
        addButton(row, getString(R.string.console_display_button), v -> chooseDisplay());
        addButton(row, getString(R.string.capture_button), v -> captureImage());
        mouseModeButton = addButton(row, getString(R.string.mouse_mode_relative), v -> toggleMouseMode());
        addButton(row, getString(R.string.mouse_calibrate_button), v -> calibrateMouse());
        recordStatus = new TextView(this);
        row.addView(recordStatus);
        recordButton = addButton(row, getString(R.string.capture_record_start), v -> toggleRecording());
    }

    private static final String MOUSE_MODE_PREFS = "mouse_mode";
    private Button mouseModeButton;

    /** Souris absolue par défaut si le contrôleur la gère ; le choix de l'utilisateur est mémorisé par serveur. */
    private void applyMouseMode(ConsoleSession cs) {
        boolean supported = cs != null && cs.supportsAbsoluteMouse();
        boolean absolute = supported && getSharedPreferences(MOUSE_MODE_PREFS, MODE_PRIVATE).getBoolean(serverId, true);
        view.setAbsoluteMode(absolute);
        if (supported) {
            send(c -> c.setAbsoluteMouse(absolute));
        }
        if (mouseModeButton != null) {
            mouseModeButton.setText(absolute ? R.string.mouse_mode_absolute : R.string.mouse_mode_relative);
            mouseModeButton.setEnabled(supported || absolute);
        }
    }

    private void toggleMouseMode() {
        final ConsoleSession cs = active;
        if (cs == null || !cs.supportsAbsoluteMouse()) {
            Toast.makeText(this, R.string.mouse_mode_unsupported, Toast.LENGTH_LONG).show();
            return;
        }
        boolean absolute = !view.isAbsoluteMode();
        getSharedPreferences(MOUSE_MODE_PREFS, MODE_PRIVATE).edit().putBoolean(serverId, absolute).apply();
        applyMouseMode(cs);
        Toast.makeText(this, absolute ? R.string.mouse_mode_absolute_hint : R.string.mouse_mode_relative_hint,
                Toast.LENGTH_LONG).show();
    }

    private static final String CALIBRATION_PREFS = "mouse_calibration";
    private volatile boolean calibrating;

    /** Calibration mémorisée pour ce serveur (clé : identifiant du serveur). */
    private void loadMouseCalibration() {
        String text = getSharedPreferences(CALIBRATION_PREFS, MODE_PRIVATE).getString(serverId, null);
        view.setMouseCalibration(eu.lerenard.ilo.core.kvm.pointer.MouseCalibration.parse(text));
    }

    /** Mesure l'accélération de l'hôte (pointeur visible dans la vidéo requis), puis mémorise la courbe. */
    private void calibrateMouse() {
        final ConsoleSession session = active;
        final Conn current = conn;
        if (calibrating) {
            calibrating = false;
            return;
        }
        if (session == null || current == null || current.buffer.width() <= 0) {
            Toast.makeText(this, R.string.mouse_calibrate_no_image, Toast.LENGTH_LONG).show();
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setMessage(R.string.mouse_calibrate_confirm)
                .setNegativeButton(R.string.core_cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    calibrating = true;
                    view.setInputBlocked(true);
                    Thread worker = new Thread(() -> {
                        String message;
                        try {
                            eu.lerenard.ilo.core.kvm.pointer.MouseCalibration result =
                                    new eu.lerenard.ilo.core.kvm.pointer.MouseCalibrator().calibrate(session, current.buffer,
                                            percent -> runOnUiThread(() -> Toast.makeText(this,
                                                    getString(R.string.mouse_calibrate_progress, percent), Toast.LENGTH_SHORT).show()),
                                            () -> !calibrating || isFinishing());
                            getSharedPreferences(CALIBRATION_PREFS, MODE_PRIVATE).edit()
                                    .putString(serverId, result.serialize()).apply();
                            runOnUiThread(() -> view.setMouseCalibration(result));
                            message = getString(R.string.mouse_calibrate_done);
                        } catch (eu.lerenard.ilo.core.kvm.pointer.MouseCalibrator.CalibrationException failure) {
                            message = failure.getMessage();
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            message = null;
                        } finally {
                            calibrating = false;
                            runOnUiThread(() -> view.setInputBlocked(false));
                        }
                        if (message != null) {
                            final String text = message;
                            runOnUiThread(() -> Toast.makeText(this, text, Toast.LENGTH_LONG).show());
                        }
                    }, "ilo-mouse-calibration");
                    worker.setDaemon(true);
                    worker.start();
                })
                .show();
    }

    private String captureName(String extension) {
        String safe = server.name == null || server.name.isEmpty() ? server.host : server.name;
        safe = safe.replaceAll("[^A-Za-z0-9._-]", "_");
        return safe + "-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date())
                + "." + extension;
    }

    private void captureImage() {
        Bitmap frame = view.snapshotCurrentBitmap();
        if (frame == null) {
            Toast.makeText(this, R.string.capture_no_frame, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, captureName("png"));
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/iLO Renard");
            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("MediaStore indisponible");
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null || !frame.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    getContentResolver().delete(uri, null, null);
                    throw new IOException("Unable to write PNG image");
                }
            }
            Toast.makeText(this, getString(R.string.capture_saved, uri.toString()), Toast.LENGTH_LONG).show();
        } catch (IOException e) {
            Toast.makeText(this, R.string.capture_failed, Toast.LENGTH_LONG).show();
            Log.w(TAG, "Capture PNG", e);
        } finally { frame.recycle(); }
    }

    private Uri publishVideo(File file) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, captureName("avi"));
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/x-msvideo");
        values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/iLO Renard");
        Uri uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("MediaStore indisponible");
        try (InputStream in = new java.io.FileInputStream(file);
             OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out == null) throw new IOException("Ouverture MediaStore impossible");
            byte[] data = new byte[32768];
            int n;
            while ((n = in.read(data)) != -1) out.write(data, 0, n);
        } catch (IOException e) {
            getContentResolver().delete(uri, null, null);
            throw e;
        }
        return uri;
    }

    private void toggleRecording() {
        if (recording != null) {
            recording.stopping = true;
            captureHandler.removeCallbacks(sampleCapture);
            recordButton.setEnabled(false);
            return;
        }
        RecordJob job = new RecordJob();
        recording = job;
        recordButton.setText(R.string.capture_record_stop);
        captureHandler.post(sampleCapture);
        Thread worker = new Thread(job, "ilo-console-record");
        worker.setDaemon(true);
        worker.start();
    }

    private void buildKeys(LinearLayout row) {
        key(row, getString(R.string.console_key_enter), CoreHidKeys.ENTER);
        key(row, getString(R.string.console_key_backspace), CoreHidKeys.BACKSPACE);
        key(row, getString(R.string.core_key_esc), CoreHidKeys.ESCAPE);
        key(row, "Tab", CoreHidKeys.TAB);
        sticky(row, "Ctrl", CoreHidKeys.LEFT_CTRL);
        sticky(row, "Alt", CoreHidKeys.LEFT_ALT);
        sticky(row, getString(R.string.core_key_shift), CoreHidKeys.LEFT_SHIFT);
        sticky(row, "Win", CoreHidKeys.LEFT_GUI);
        for (int i = 0; i < 12; i++) {
            key(row, "F" + (i + 1), CoreHidKeys.F1 + i);
        }
        key(row, "←", CoreHidKeys.LEFT);
        key(row, "↑", CoreHidKeys.UP);
        key(row, "↓", CoreHidKeys.DOWN);
        key(row, "→", CoreHidKeys.RIGHT);
        key(row, getString(R.string.core_key_delete), CoreHidKeys.DELETE);
        key(row, getString(R.string.core_key_insert), CoreHidKeys.INSERT);
        key(row, getString(R.string.core_key_home), CoreHidKeys.HOME);
        key(row, getString(R.string.core_key_end), CoreHidKeys.END);
        key(row, getString(R.string.core_key_pgup), CoreHidKeys.PAGE_UP);
        key(row, getString(R.string.core_key_pgdn), CoreHidKeys.PAGE_DOWN);
        addButton(row, getString(R.string.core_key_cad), v -> {
            send(ConsoleSession::ctrlAltDel);
            releaseSticky();
        });
    }

    private void key(LinearLayout row, String label, final int hid) {
        addButton(row, label, v -> tap(hid));
    }

    private void sticky(LinearLayout row, String label, final int hid) {
        stickyButtons.put(hid, addButton(row, label, v -> toggleSticky(hid)));
    }

    private int layoutLabel() {
        return keyboardLayout == ConsoleKeyboardLayout.AZERTY
                ? R.string.console_layout_azerty : R.string.console_layout_qwerty;
    }

    private void chooseLayout() {
        String[] layouts = {getString(R.string.console_layout_qwerty), getString(R.string.console_layout_azerty)};
        new AlertDialog.Builder(this).setTitle(R.string.console_layout_title)
                .setSingleChoiceItems(layouts, keyboardLayout.ordinal(), (dialog, choice) -> {
                    releaseAll();
                    keyboardLayout = ConsoleKeyboardLayout.values()[choice];
                    getPreferences(MODE_PRIVATE).edit().putBoolean(serverId, choice == 1).apply();
                    layoutButton.setText(layoutLabel());
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.core_cancel, null)
                .setOnDismissListener(d -> view.requestFocus())
                .show();
    }

    private static final float[] DISPLAY_SCALES = {0f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f};

    private String zoomKey() {
        return "zoom:" + serverId;
    }

    private int savedDisplayChoice() {
        float saved = getPreferences(MODE_PRIVATE).getFloat(zoomKey(), 0f);
        for (int i = 0; i < DISPLAY_SCALES.length; i++) {
            if (DISPLAY_SCALES[i] == saved) {
                return i;
            }
        }
        return 0;
    }

    private void chooseDisplay() {
        String[] labels = new String[DISPLAY_SCALES.length];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = DISPLAY_SCALES[i] == 0f ? getString(R.string.console_display_fit)
                    : Math.round(DISPLAY_SCALES[i] * 100) + " %";
        }
        new AlertDialog.Builder(this).setTitle(R.string.console_display_title)
                .setSingleChoiceItems(labels, savedDisplayChoice(), (dialog, choice) -> {
                    getPreferences(MODE_PRIVATE).edit().putFloat(zoomKey(), DISPLAY_SCALES[choice]).apply();
                    view.setDisplayScale(DISPLAY_SCALES[choice]);
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.core_cancel, null)
                .setOnDismissListener(d -> view.requestFocus())
                .show();
    }

    private void toggleKeyboard() {
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(view);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), view);
        if (insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())) {
            controller.hide(WindowInsetsCompat.Type.ime());
        } else {
            view.requestFocus();
            controller.show(WindowInsetsCompat.Type.ime());
        }
    }

    private void askText() {
        final EditText input = new EditText(this);
        input.setHint(R.string.core_console_text_hint);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle(R.string.core_console_send_text)
                .setView(input)
                .setPositiveButton(R.string.core_console_send, (d, w) -> {
                    String t = input.getText().toString();
                    if (!t.isEmpty()) {
                        typeText(t);
                    }
                })
                .setNegativeButton(R.string.core_cancel, null)
                .setOnDismissListener(d -> view.requestFocus())
                .show();
    }
}
