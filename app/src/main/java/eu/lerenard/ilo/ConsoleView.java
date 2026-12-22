package eu.lerenard.ilo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewConfiguration;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import eu.lerenard.ilo.core.kvm.FrameBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Affiche l'écran distant ({@link FrameBuffer}) dans une {@link SurfaceView} avec zoom et
 * déplacement, et transforme les gestes en événements souris « pavé tactile » : un doigt déplace,
 * appui bref = clic gauche, appui à deux doigts = clic droit, appui long puis glisser = bouton
 * gauche maintenu. Les événements sont remis à un {@link Listener} sur le thread UI.
 */
public final class ConsoleView extends SurfaceView implements SurfaceHolder.Callback {
    public interface Listener {
        void onMouseMove(int dx, int dy);

        /** Mode absolu : position en pixels de l'écran distant. */
        void onMouseMoveTo(int x, int y);

        /** 1 gauche, 2 droit. */
        void onMouseButton(int button, boolean down);

        /** Touche physique ou virtuelle ; renvoie vrai si elle est consommée. */
        boolean onKey(int keyCode, KeyEvent event, boolean down);

        /** Texte saisi par le clavier logiciel. */
        void onText(String text);
    }

    private static final int MAX_STEP = 100;
    private static final long TAP_MAX_MS = 300;
    private static final float MAX_ZOOM = 6f;

    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private final AtomicBoolean drawPending = new AtomicBoolean();
    private final AtomicBoolean frameDirty = new AtomicBoolean();
    private final Runnable drawRunnable = this::draw;
    private final ScaleGestureDetector scaleDetector;
    private final int touchSlop;
    private final long longPressMs;

    private volatile FrameBuffer buffer;
    private Listener listener;
    private boolean surfaceReady;
    private Bitmap bitmap;
    private int[] pixels;
    private int bmpW;
    private int bmpH;
    private String message = "";

    // Transformation image → vue.
    private float scale = 1f;
    private float tx;
    private float ty;
    private boolean userZoomed;
    private float preset;

    // État des gestes.
    private boolean gestureCancelled;
    private boolean moved;
    private boolean dragging;
    private float downX;
    private float downY;
    private float lastX;
    private float lastY;
    private final eu.lerenard.ilo.core.kvm.pointer.MouseCompensator compensator =
            new eu.lerenard.ilo.core.kvm.pointer.MouseCompensator();
    private volatile boolean inputBlocked;
    private boolean absoluteMode;
    private long downTime;
    private boolean twoFingers;
    private boolean twoMoved;
    private long twoDownTime;
    private float lastMidX;
    private float lastMidY;
    private float twoStartMidX;
    private float twoStartMidY;
    private boolean scaling;
    private final Runnable longPress = () -> {
        if (!moved && !gestureCancelled && !twoFingers) {
            dragging = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            if (listener != null) {
                listener.onMouseButton(1, true);
            }
        }
    };

    public ConsoleView(Context context, AttributeSet attrs) {
        super(context, attrs);
        getHolder().addCallback(this);
        setFocusable(true);
        setFocusableInTouchMode(true);
        textPaint.setColor(getResources().getColor(R.color.core_console_text, null));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(CoreUi.dp(context, 16));
        ViewConfiguration vc = ViewConfiguration.get(context);
        touchSlop = vc.getScaledTouchSlop();
        longPressMs = ViewConfiguration.getLongPressTimeout();
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector d) {
                scaling = true;
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoomBy(d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                scaling = false;
            }
        });
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /** Branche un nouvel écran distant (thread UI) ; null le débranche. */
    public void setFrameBuffer(FrameBuffer fb) {
        buffer = fb;
        userZoomed = false;
        bmpW = 0;
        bmpH = 0;
        if (fb != null) {
            fb.setListener(this::invalidateFrame);
        }
        invalidateFrame();
    }

    /** Message affiché au centre quand il n'y a pas d'image (« Pas de signal vidéo », etc.). */
    public void setMessage(String m) {
        message = m == null ? "" : m;
        requestDraw();
    }

    // Image courante ; la copie reste indépendante des trames suivantes.
    /** Copie l’image distante actuellement affichée, ou null avant la première trame. Thread UI uniquement. */
    public Bitmap snapshotCurrentBitmap() {
        return bitmap == null ? null : bitmap.copy(Bitmap.Config.ARGB_8888, false);
    }

    public void invalidateFrame() {
        frameDirty.set(true);
        requestDraw();
    }

    private void requestDraw() {
        if (drawPending.compareAndSet(false, true)) {
            postDelayed(drawRunnable, 25);
        }
    }

    // --- Surface ---

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        requestDraw();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (!userZoomed) {
            place();
        } else {
            clamp();
        }
        requestDraw();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        removeCallbacks(drawRunnable);
        drawPending.set(false);
    }

    private void draw() {
        drawPending.set(false);
        if (!surfaceReady) {
            return;
        }
        FrameBuffer fb = buffer;
        if (fb != null && frameDirty.getAndSet(false)) {
            int w = fb.width();
            int h = fb.height();
            if (w <= 0 || h <= 0) {
                bitmap = null;
                bmpW = 0;
                bmpH = 0;
            } else {
                boolean sizeChanged = w != bmpW || h != bmpH;
                int[] px = sizeChanged ? new int[w * h] : pixels;
                if (fb.copyPixels(px)) {
                    if (sizeChanged) {
                        pixels = px;
                        bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                        bmpW = w;
                        bmpH = h;
                        if (!userZoomed) {
                            place();
                        } else {
                            clamp();
                        }
                    }
                    bitmap.setPixels(pixels, 0, w, 0, 0, w, h);
                } else {
                    // Dimensions modifiées entre-temps : relire au prochain passage.
                    frameDirty.set(true);
                    requestDraw();
                }
            }
        }
        Canvas c = getHolder().lockCanvas();
        if (c == null) {
            return;
        }
        try {
            c.drawColor(Color.BLACK);
            if (bitmap != null) {
                matrix.setScale(scale, scale);
                matrix.postTranslate(tx, ty);
                bitmapPaint.setFilterBitmap(scale < 1f);
                c.drawBitmap(bitmap, matrix, bitmapPaint);
            } else if (!message.isEmpty()) {
                c.drawText(message, getWidth() / 2f, getHeight() / 2f, textPaint);
            }
        } finally {
            getHolder().unlockCanvasAndPost(c);
        }
    }

    // --- Transformation ---

    private float fitScale() {
        if (bmpW <= 0 || bmpH <= 0 || getWidth() <= 0 || getHeight() <= 0) {
            return 1f;
        }
        return Math.min(getWidth() / (float) bmpW, getHeight() / (float) bmpH);
    }

    private void fit() {
        scale = fitScale();
        tx = (getWidth() - bmpW * scale) / 2f;
        ty = (getHeight() - bmpH * scale) / 2f;
    }

    /** Taille choisie dans le menu : facteur de la taille native, ou 0 pour ajuster à l'écran. */
    public void setDisplayScale(float nativeFactor) {
        preset = Math.max(0f, nativeFactor);
        userZoomed = false;
        place();
        requestDraw();
    }

    private void place() {
        if (preset <= 0f || bmpW <= 0 || bmpH <= 0 || getWidth() <= 0 || getHeight() <= 0) {
            fit();
            return;
        }
        scale = preset;
        tx = (getWidth() - bmpW * scale) / 2f;
        ty = (getHeight() - bmpH * scale) / 2f;
        clamp();
    }

    private void zoomBy(float factor, float fx, float fy) {
        float fit = fitScale();
        float target = Math.max(fit, Math.min(fit * MAX_ZOOM, scale * factor));
        float f = target / scale;
        tx = fx - (fx - tx) * f;
        ty = fy - (fy - ty) * f;
        scale = target;
        userZoomed = true;
        clamp();
        requestDraw();
    }

    private void clamp() {
        float iw = bmpW * scale;
        float ih = bmpH * scale;
        tx = iw <= getWidth() ? (getWidth() - iw) / 2f : Math.max(getWidth() - iw, Math.min(0f, tx));
        ty = ih <= getHeight() ? (getHeight() - ih) / 2f : Math.max(getHeight() - ih, Math.min(0f, ty));
    }

    // --- Gestes ---

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaleDetector.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                requestFocus();
                gestureCancelled = false;
                moved = false;
                dragging = false;
                twoFingers = false;
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                compensator.reset();
                if (absoluteMode) {
                    sendAbsolute(e.getX(), e.getY());
                }
                downTime = e.getEventTime();
                postDelayed(longPress, longPressMs);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (e.getPointerCount() == 2) {
                    removeCallbacks(longPress);
                    releaseDrag();
                    gestureCancelled = true;
                    twoFingers = true;
                    twoMoved = false;
                    twoDownTime = e.getEventTime();
                    lastMidX = twoStartMidX = (e.getX(0) + e.getX(1)) / 2f;
                    lastMidY = twoStartMidY = (e.getY(0) + e.getY(1)) / 2f;
                } else {
                    twoMoved = true;
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (e.getPointerCount() >= 2) {
                    moveTwoFingers(e);
                } else if (!gestureCancelled) {
                    moveOneFinger(e);
                }
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                if (twoFingers && e.getPointerCount() == 2 && !twoMoved && !scaling
                        && e.getEventTime() - twoDownTime < TAP_MAX_MS && listener != null) {
                    listener.onMouseButton(2, true);
                    listener.onMouseButton(2, false);
                    twoMoved = true;
                }
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                if (dragging) {
                    releaseDrag();
                } else if (!gestureCancelled && !moved && e.getEventTime() - downTime < TAP_MAX_MS
                        && listener != null) {
                    listener.onMouseButton(1, true);
                    listener.onMouseButton(1, false);
                }
                twoFingers = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                releaseDrag();
                twoFingers = false;
                gestureCancelled = true;
                return true;
            default:
                return true;
        }
    }

    private void moveOneFinger(MotionEvent e) {
        float x = e.getX();
        float y = e.getY();
        if (!moved && !dragging) {
            if (Math.hypot(x - downX, y - downY) <= touchSlop) {
                return;
            }
            moved = true;
            removeCallbacks(longPress);
        }
        float rx = (x - lastX) / scale;
        float ry = (y - lastY) / scale;
        lastX = x;
        lastY = y;
        if (inputBlocked) {
            return;
        }
        if (absoluteMode) {
            sendAbsolute(x, y);
            return;
        }
        for (int[] event : compensator.plan(rx, ry)) {
            sendMove(event[0], event[1]);
        }
    }

    /** Mode absolu : le pointeur distant se place sous le doigt (si le contrôleur et l'hôte le permettent). */
    public void setAbsoluteMode(boolean absolute) {
        absoluteMode = absolute;
    }

    public boolean isAbsoluteMode() {
        return absoluteMode;
    }

    private void sendAbsolute(float touchX, float touchY) {
        if (listener == null || inputBlocked || bmpW <= 0 || bmpH <= 0 || scale <= 0) {
            return;
        }
        int rx = Math.max(0, Math.min(bmpW - 1, Math.round((touchX - tx) / scale)));
        int ry = Math.max(0, Math.min(bmpH - 1, Math.round((touchY - ty) / scale)));
        listener.onMouseMoveTo(rx, ry);
    }

    /** Courbe d'accélération mesurée de l'hôte ({@code null} : aucune compensation). */
    public void setMouseCalibration(eu.lerenard.ilo.core.kvm.pointer.MouseCalibration calibration) {
        compensator.setCalibration(calibration);
    }

    public boolean isMouseCalibrated() {
        return !compensator.calibration().isIdentity();
    }

    /** Ignore les gestes de déplacement (pendant un calibrage). */
    public void setInputBlocked(boolean blocked) {
        inputBlocked = blocked;
    }

    private void sendMove(int dx, int dy) {
        if (listener == null) {
            return;
        }
        while (dx != 0 || dy != 0) {
            int sx = Math.max(-MAX_STEP, Math.min(MAX_STEP, dx));
            int sy = Math.max(-MAX_STEP, Math.min(MAX_STEP, dy));
            listener.onMouseMove(sx, sy);
            dx -= sx;
            dy -= sy;
        }
    }

    private void moveTwoFingers(MotionEvent e) {
        float mx = (e.getX(0) + e.getX(1)) / 2f;
        float my = (e.getY(0) + e.getY(1)) / 2f;
        if (!twoMoved && Math.hypot(mx - twoStartMidX, my - twoStartMidY) > touchSlop * 2) {
            twoMoved = true;
        }
        if (twoMoved || scaling) {
            tx += mx - lastMidX;
            ty += my - lastMidY;
            userZoomed = true;
            clamp();
            requestDraw();
        }
        lastMidX = mx;
        lastMidY = my;
    }

    /** Relâche le bouton gauche s'il est maintenu par un appui long. */
    public void releaseDrag() {
        if (dragging) {
            dragging = false;
            if (listener != null) {
                listener.onMouseButton(1, false);
            }
        }
    }

    // --- Clavier ---

    @Override
    public boolean onCheckIsTextEditor() {
        return true;
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_ENTER_ACTION;
        return new TextConnection();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (listener != null && listener.onKey(keyCode, event, true)) {
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (listener != null && listener.onKey(keyCode, event, false)) {
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    /**
     * Les claviers logiciels envoient surtout du texte (commit/composition) : on le répercute en
     * frappe en ne transmettant que la différence avec le texte en cours de composition.
     */
    private final class TextConnection extends BaseInputConnection {
        private String composing = "";

        TextConnection() {
            super(ConsoleView.this, false);
        }

        private void apply(String now) {
            int common = 0;
            int max = Math.min(composing.length(), now.length());
            while (common < max && composing.charAt(common) == now.charAt(common)) {
                common++;
            }
            if (listener == null) {
                return;
            }
            for (int i = composing.length() - common; i > 0; i--) {
                keyPress(KeyEvent.KEYCODE_DEL);
            }
            if (now.length() > common) {
                listener.onText(now.substring(common));
            }
        }

        private void keyPress(int keyCode) {
            long t = System.currentTimeMillis();
            listener.onKey(keyCode, new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0), true);
            listener.onKey(keyCode, new KeyEvent(t, t, KeyEvent.ACTION_UP, keyCode, 0), false);
        }

        @Override
        public boolean setComposingText(CharSequence text, int newCursorPosition) {
            String now = text.toString();
            apply(now);
            composing = now;
            return true;
        }

        @Override
        public boolean commitText(CharSequence text, int newCursorPosition) {
            apply(text.toString());
            composing = "";
            return true;
        }

        @Override
        public boolean finishComposingText() {
            composing = "";
            return true;
        }

        @Override
        public boolean performEditorAction(int actionCode) {
            if (listener == null) {
                return false;
            }
            composing = "";
            keyPress(KeyEvent.KEYCODE_ENTER);
            return true;
        }

        @Override
        public boolean deleteSurroundingTextInCodePoints(int before, int after) {
            return deleteSurroundingText(before, after);
        }

        @Override
        public boolean deleteSurroundingText(int before, int after) {
            composing = "";
            if (listener != null) {
                for (int i = 0; i < before; i++) {
                    keyPress(KeyEvent.KEYCODE_DEL);
                }
                for (int i = 0; i < after; i++) {
                    keyPress(KeyEvent.KEYCODE_FORWARD_DEL);
                }
            }
            return true;
        }
    }
}
