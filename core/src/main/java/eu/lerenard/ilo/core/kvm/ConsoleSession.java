package eu.lerenard.ilo.core.kvm;

import java.io.Closeable;

/**
 * Session de console distante ouverte. Les codes {@code hidUsage} sont les usages HID clavier
 * (page 0x07) ; chaque implémentation les traduit vers son protocole. Boutons souris : 1 gauche,
 * 2 droit, 3 milieu.
 */
public interface ConsoleSession extends Closeable {
    void keyDown(int hidUsage);

    void keyUp(int hidUsage);

    void releaseAllKeys();

    void typeText(String text);

    void mouseMove(int dx, int dy);

    void mouseButton(int button, boolean down);

    /** Vrai si le contrôleur sait placer le pointeur de l'hôte à une position absolue (si l'hôte le suit). */
    default boolean supportsAbsoluteMouse() {
        return false;
    }

    /**
     * Active ou coupe le mode souris absolue ({@code false} : déplacements relatifs). Sans effet si
     * {@link #supportsAbsoluteMouse()} est faux.
     */
    default void setAbsoluteMouse(boolean absolute) {
    }

    /** Position du pointeur en pixels de l'écran distant (origine en haut à gauche), en mode absolu. */
    default void mouseMoveTo(int x, int y) {
    }

    void ctrlAltDel();

    void refresh();

    boolean isOpen();

    @Override
    void close();
}
