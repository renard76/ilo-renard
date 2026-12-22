package eu.lerenard.ilo.core.kvm;

/**
 * Image ARGB de la console distante, alimentée par les événements d'un {@link FrameSink}. Les
 * événements arrivent du thread de lecture de la console ; {@link #copyPixels(int[])} peut être
 * appelé depuis n'importe quel thread (UI). Les blocs qui dépassent l'image sont rognés.
 * Les autres événements sont transmis tels quels au {@link FrameSink} optionnel.
 */
public final class FrameBuffer implements FrameSink, eu.lerenard.ilo.core.kvm.pointer.PixelSource {
    private static final int BLACK = 0xFF000000;

    private final FrameSink delegate;
    private final Object lock = new Object();
    private int[] pixels = new int[0];
    private int width;
    private int height;
    private volatile Runnable listener;

    /** @param delegateOrNull récepteur à qui relayer tous les événements, ou null. */
    public FrameBuffer(FrameSink delegateOrNull) {
        this.delegate = delegateOrNull;
    }

    @Override
    public int width() {
        synchronized (lock) {
            return width;
        }
    }

    @Override
    public int height() {
        synchronized (lock) {
            return height;
        }
    }

    /**
     * Copie l'image courante dans {@code dst}.
     *
     * @return faux (sans rien copier) si {@code dst.length != width * height}.
     */
    @Override
    public boolean copyPixels(int[] dst) {
        synchronized (lock) {
            if (dst == null || dst.length != width * height) {
                return false;
            }
            System.arraycopy(pixels, 0, dst, 0, dst.length);
            return true;
        }
    }

    /** Appelé (depuis le thread de lecture) après chaque modification de l'image. */
    public void setListener(Runnable onDirty) {
        this.listener = onDirty;
    }

    private void dirty() {
        Runnable l = listener;
        if (l != null) {
            l.run();
        }
    }

    @Override
    public void onConnected() {
        if (delegate != null) {
            delegate.onConnected();
        }
    }

    @Override
    public void onResize(int w, int h) {
        synchronized (lock) {
            int nw = Math.max(0, w);
            int nh = Math.max(0, h);
            if (nw != width || nh != height) {
                int[] np = new int[nw * nh];
                java.util.Arrays.fill(np, BLACK);
                pixels = np;
                width = nw;
                height = nh;
            }
        }
        if (delegate != null) {
            delegate.onResize(w, h);
        }
        dirty();
    }

    @Override
    public void onBlock(int x, int y, int w, int h, int[] argb) {
        boolean changed = false;
        synchronized (lock) {
            int x0 = Math.max(0, x);
            int y0 = Math.max(0, y);
            int x1 = Math.min(width, x + w);
            int y1 = Math.min(height, y + h);
            if (x1 > x0 && y1 > y0) {
                int n = x1 - x0;
                for (int row = y0; row < y1; row++) {
                    System.arraycopy(argb, (row - y) * w + (x0 - x), pixels, row * width + x0, n);
                }
                changed = true;
            }
        }
        if (delegate != null) {
            delegate.onBlock(x, y, w, h, argb);
        }
        if (changed) {
            dirty();
        }
    }

    @Override
    public void onStatus(String field, String text) {
        if (delegate != null) {
            delegate.onStatus(field, text);
        }
    }

    @Override
    public void onSeized() {
        if (delegate != null) {
            delegate.onSeized();
        }
    }

    @Override
    public void onClosed(String reasonOrNull) {
        if (delegate != null) {
            delegate.onClosed(reasonOrNull);
        }
    }
}
