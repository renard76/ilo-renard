package eu.lerenard.ilo.core.kvm;

/** Récepteur des événements d'une console distante. Appelé depuis le thread de lecture de la console. */
public interface FrameSink {
    void onConnected();

    void onResize(int width, int height);

    /**
     * Bloc ARGB opaque de {@code w}×{@code h}, ligne par ligne, placé en (x, y).
     * Le tableau est emprunté le temps de l'appel ; copier les pixels avant toute utilisation différée.
     */
    void onBlock(int x, int y, int w, int h, int[] argb);

    void onStatus(String field, String text);

    /** Un autre client a pris la main sur la console. */
    void onSeized();

    /** Fin de la console ; {@code reasonOrNull} est null pour une fermeture normale. */
    void onClosed(String reasonOrNull);
}
