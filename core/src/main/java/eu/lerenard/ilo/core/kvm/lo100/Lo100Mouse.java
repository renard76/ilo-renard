package eu.lerenard.ilo.core.kvm.lo100;

import java.util.function.Consumer;

/**
 * Souris relative de l'applet Mahogany (réglage par défaut {@code mouse.mode=2}) : déplacements {@code MouseMove}
 * en pixels, boutons {@code ButtonStateAtRelative}, et synchronisation du pointeur de l'hôte au coin (0, 0) avec
 * {@code ButtonStateAtAbsolute} à la prise de contrôle et à chaque changement de mode vidéo.
 */
final class Lo100Mouse {
    private final Consumer<byte[]> send;
    private int width;
    private int height;
    private int buttons;

    Lo100Mouse(Consumer<byte[]> send) {
        this.send = send;
    }

    /** Même ordre que l'applet : mode absolu coupé, mode relatif, indicateurs de touches, puis synchronisation. */
    void beginControl() {
        buttons = 0;
        send.accept(Lo100Wire.clientAbsoluteMode(false));
        send.accept(Lo100Wire.clientRelativeMode(true, false));
        send.accept(Lo100Wire.requestKeyIndicators());
        synchronize();
    }

    void reset() {
        buttons = 0;
    }

    void resize(int width, int height, boolean hasControl) {
        if (this.width == width && this.height == height) {
            return;
        }
        this.width = width;
        this.height = height;
        if (hasControl && width > 0 && height > 0) {
            synchronize();
        }
    }

    void move(int dx, int dy) {
        if (dx != 0 || dy != 0) {
            send.accept(Lo100Wire.mouseMove(dx, dy));
        }
    }

    void button(int button, boolean down) {
        if (button < 1 || button > 3) {
            return;
        }
        int bit = 1 << (button - 1);
        int next = down ? buttons | bit : buttons & ~bit;
        if (next != buttons) {
            buttons = next;
            send.accept(Lo100Wire.buttonStateRelative(0, 0,
                    (buttons & 1) != 0, (buttons & 2) != 0, (buttons & 4) != 0));
        }
    }

    void releaseButtons() {
        if (buttons != 0) {
            buttons = 0;
            send.accept(Lo100Wire.buttonStateRelative(0, 0, false, false, false));
        }
    }

    private void synchronize() {
        send.accept(Lo100Wire.buttonStateAbsolute(0, 0, (buttons & 1) != 0, (buttons & 2) != 0, (buttons & 4) != 0));
    }
}
