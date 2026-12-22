package eu.lerenard.ilo.desktop;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import javax.swing.JComponent;
import javax.swing.JViewport;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/** Image de la console dans un viewport. Le décodeur ne touche jamais à l'image peinte par Swing. */
final class ConsoleCanvas extends JComponent implements Scrollable {
    private static final long serialVersionUID = 1L;

    enum Zoom {
        FIT("console.zoom.fit", 0), HALF("console.zoom.half", 0.5), THREE_QUARTERS("console.zoom.three_quarters", 0.75), NATIVE("console.zoom.native", 1),
        QUARTER_MORE("console.zoom.quarter_more", 1.25), LARGE("console.zoom.large", 1.5), DOUBLE("console.zoom.double", 2), TRIPLE("console.zoom.triple", 3);

        private final String key;
        private final double factor;

        Zoom(String key, double factor) {
            this.key = key;
            this.factor = factor;
        }

        @Override
        public String toString() {
            return I18n.t(key);
        }
    }

    private static final int SCROLL_UNIT = 32;
    private final Object videoLock = new Object();
    private PendingFrame pending;
    private boolean presentationQueued;
    private boolean stopped;

    // Swing uniquement.
    private PendingFrame presented;
    private final Timer ticker;
    private BufferedImage image;
    private int[] imagePixels;
    private Zoom zoom = Zoom.FIT;
    private String message = "";

    ConsoleCanvas() {
        setOpaque(true);
        setFocusable(true);
        setFocusTraversalKeysEnabled(false); // Tab doit atteindre la machine distante
        setBackground(Color.BLACK);
        ticker = new Timer(20, e -> presentVideo());
        ticker.setRepeats(false); // un seul rendu par rafale, aucun réveil si l'image ne change pas
    }

    void stop() {
        synchronized (videoLock) {
            stopped = true;
            pending = null;
        }
        ticker.stop();
    }

    void setMessage(String m) {
        String text = m == null ? "" : m;
        if (!message.equals(text)) {
            message = text;
            if (image == null) {
                repaint();
            }
        }
    }

    void setVideoSize(int w, int h) {
        synchronized (videoLock) {
            if (stopped) {
                return;
            }
            if (w <= 0 || h <= 0) {
                if (pending == null) {
                    return;
                }
                pending = null;
            } else {
                if (pending != null && pending.width == w && pending.height == h) {
                    return;
                }
                pending = new PendingFrame(w, h);
            }
            queuePresentation();
        }
    }

    void submitBlock(int x, int y, int w, int h, int[] argb) {
        synchronized (videoLock) {
            if (pending != null && pending.apply(x, y, w, h, argb)) {
                queuePresentation();
            }
        }
    }

    /** Sous videoLock, seul le premier bloc en attente réveille Swing. */
    private void queuePresentation() {
        if (!presentationQueued) {
            presentationQueued = true;
            SwingUtilities.invokeLater(() -> {
                if (!stopped) {
                    ticker.start();
                }
            });
        }
    }

    // Publie les lignes modifiées ; le rendu (et sa mise à l'échelle) est hors du verrou vidéo.
    /** Copie l’image courante ; appelable depuis le thread Swing. */
    BufferedImage snapshot() {
        if (image == null) return null;
        BufferedImage copy = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = copy.createGraphics();
        try { g.drawImage(image, 0, 0, null); } finally { g.dispose(); }
        return copy;
    }

    /** Copie les pixels de l'image distante (tout thread sauf Swing) ; faux si la taille ne correspond pas. */
    boolean copyRemotePixels(int[] dst) {
        boolean[] ok = {false};
        Runnable copy = () -> {
            int[] src = imagePixels;
            if (src != null && src.length == dst.length) {
                System.arraycopy(src, 0, dst, 0, dst.length);
                ok[0] = true;
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            copy.run();
        } else {
            try {
                SwingUtilities.invokeAndWait(copy);
            } catch (java.lang.reflect.InvocationTargetException | InterruptedException e) {
                return false;
            }
        }
        return ok[0];
    }

    void presentVideo() {
        boolean resized;
        int left = Integer.MAX_VALUE;
        int right = 0;
        int top = 0;
        int bottom = 0;
        synchronized (videoLock) {
            presentationQueued = false;
            if (stopped) {
                return;
            }
            resized = presented != pending;
            if (resized) {
                presented = pending;
                image = presented == null ? null
                        : new BufferedImage(presented.width, presented.height, BufferedImage.TYPE_INT_RGB);
                imagePixels = image == null ? null : ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
            }
            if (presented != null) {
                top = presented.top;
                bottom = presented.bottom;
                for (int row = top; row < bottom; row++) {
                    int end = presented.right[row];
                    if (end != 0) {
                        int start = presented.left[row];
                        int offset = row * presented.width + start;
                        System.arraycopy(presented.pixels, offset, imagePixels, offset, end - start);
                        left = Math.min(left, start);
                        right = Math.max(right, end);
                        presented.right[row] = 0;
                    }
                }
                presented.top = presented.height;
                presented.bottom = 0;
            }
        }
        if (resized) {
            revalidate();
            repaint();
        } else if (right > left) {
            Rectangle bounds = imageBounds();
            double sx = (double) bounds.width / image.getWidth();
            double sy = (double) bounds.height / image.getHeight();
            int x = bounds.x + (int) Math.floor(left * sx);
            int y = bounds.y + (int) Math.floor(top * sy);
            repaint(x, y, bounds.x + (int) Math.ceil(right * sx) - x, bounds.y + (int) Math.ceil(bottom * sy) - y);
        }
    }

    /** Une seule plage sale par ligne : pas de copie des lignes intactes, pas d'allocation par bloc. */
    private static final class PendingFrame {
        final int width;
        final int height;
        final int[] pixels;
        final int[] left;
        final int[] right;
        int top;
        int bottom;

        PendingFrame(int width, int height) {
            this.width = width;
            this.height = height;
            pixels = new int[width * height];
            left = new int[height];
            right = new int[height];
            top = height;
        }

        boolean apply(int x, int y, int w, int h, int[] argb) {
            int x0 = Math.max(0, x);
            int y0 = Math.max(0, y);
            int x1 = Math.min(width, x + w);
            int y1 = Math.min(height, y + h);
            if (x1 <= x0 || y1 <= y0) {
                return false;
            }
            for (int row = y0; row < y1; row++) {
                System.arraycopy(argb, (row - y) * w + x0 - x, pixels, row * width + x0, x1 - x0);
                left[row] = right[row] == 0 ? x0 : Math.min(left[row], x0);
                right[row] = Math.max(right[row], x1);
            }
            top = Math.min(top, y0);
            bottom = Math.max(bottom, y1);
            return true;
        }
    }

    void setZoom(Zoom value) {
        zoom = value;
        revalidate();
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        return fixedSize() ? new Dimension(scaled(image.getWidth(), zoom.factor), scaled(image.getHeight(), zoom.factor))
                : getPreferredScrollableViewportSize();
    }

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return new Dimension(960, 600);
    }

    private boolean fixedSize() {
        return zoom != Zoom.FIT && image != null;
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return !fixedSize() || !(getParent() instanceof JViewport viewport)
                || viewport.getWidth() >= scaled(image.getWidth(), zoom.factor);
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return !fixedSize() || !(getParent() instanceof JViewport viewport)
                || viewport.getHeight() >= scaled(image.getHeight(), zoom.factor);
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
        return SCROLL_UNIT;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
        int size = orientation == SwingConstants.HORIZONTAL ? visible.width : visible.height;
        return Math.max(SCROLL_UNIT, size - SCROLL_UNIT);
    }

    private static int scaled(int n, double factor) {
        return Math.max(1, (int) Math.round(n * factor));
    }

    /** Échelle d'affichage de l'image distante (1 = taille réelle), ou 1 sans image. */
    double scale() {
        if (image == null) {
            return 1;
        }
        return zoom == Zoom.FIT ? fit(getWidth(), getHeight(), image.getWidth(), image.getHeight()) : zoom.factor;
    }

    static double fit(int cw, int ch, int w, int h) {
        if (w <= 0 || h <= 0 || cw <= 0 || ch <= 0) {
            return 1;
        }
        return Math.min((double) cw / w, (double) ch / h);
    }

    /** Taille de l'image distante, ou {@code null} sans signal vidéo. */
    Dimension remoteSize() {
        BufferedImage img = image;
        return img == null ? null : new Dimension(img.getWidth(), img.getHeight());
    }

    private Rectangle imageBounds() {
        double s = scale();
        int w = scaled(image.getWidth(), s);
        int h = scaled(image.getHeight(), s);
        return new Rectangle((getWidth() - w) / 2, (getHeight() - h) / 2, w, h);
    }

    Point toRemote(int x, int y) {
        Rectangle bounds = imageBounds();
        int rx = (int) ((x - bounds.x) * (double) image.getWidth() / bounds.width);
        int ry = (int) ((y - bounds.y) * (double) image.getHeight() / bounds.height);
        return new Point(Math.max(0, Math.min(image.getWidth() - 1, rx)), Math.max(0, Math.min(image.getHeight() - 1, ry)));
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        try {
            g.setColor(getBackground());
            if (image == null) {
                g.fillRect(0, 0, getWidth(), getHeight());
                g.setColor(Color.LIGHT_GRAY);
                String t = message.isEmpty() ? I18n.t("console.video.none") : message;
                int x = (getWidth() - g.getFontMetrics().stringWidth(t)) / 2;
                g.drawString(t, Math.max(4, x), getHeight() / 2);
                return;
            }
            Rectangle dst = imageBounds();
            if (dst.width < getWidth() || dst.height < getHeight()) {
                g.fillRect(0, 0, getWidth(), getHeight()); // bandes autour de l'image
            }
            if (dst.width == image.getWidth() && dst.height == image.getHeight()) {
                g.drawImage(image, dst.x, dst.y, null);
            } else {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                g.drawImage(image, dst.x, dst.y, dst.width, dst.height, null);
            }
        } finally {
            g.dispose();
        }
    }
}
