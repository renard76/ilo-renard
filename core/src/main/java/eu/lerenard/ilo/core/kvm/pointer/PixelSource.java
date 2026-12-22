package eu.lerenard.ilo.core.kvm.pointer;

/** Image courante de l'écran distant, lisible depuis n'importe quel thread. */
public interface PixelSource {
    int width();

    int height();

    /** Copie l'image ARGB dans {@code dst} ; faux (sans rien copier) si {@code dst.length != width() * height()}. */
    boolean copyPixels(int[] dst);
}
