package eu.lerenard.ilo.core.kvm.lo100;

import java.util.BitSet;
import java.util.function.Consumer;

/** État des usages HID (page 0x07). Appelé sous le verrou des entrées de la console. */
final class Lo100Keys {
    private static final int LEFT_CTRL = 0xE0;
    private static final int LEFT_SHIFT = 0xE1;
    private static final int LEFT_ALT = 0xE2;
    private static final int RIGHT_GUI = 0xE7;
    private static final int DELETE = 0x4C;

    /** Caractère non décalé de l'usage {@code 0x04 + index}. */
    private static final String UNSHIFTED = "abcdefghijklmnopqrstuvwxyz1234567890\n\u001b\b\t -=[]\\\0;'`,./";
    /** Caractère obtenu avec Maj ; {@code '\0'} si aucun. */
    private static final String SHIFTED = "ABCDEFGHIJKLMNOPQRSTUVWXYZ!@#$%^&*()\0\0\0\0\0_+{}|\0:\"~<>?";

    private final Consumer<byte[]> send;
    private final BitSet held = new BitSet(RIGHT_GUI + 1);
    private boolean capsLock;

    Lo100Keys(Consumer<byte[]> send) {
        this.send = send;
    }

    void setCapsLock(boolean capsLock) {
        this.capsLock = capsLock;
    }

    void setKey(int usage, boolean down) {
        if (held.get(usage) != down) {
            held.set(usage, down);
            send(usage, down);
        }
    }

    void releaseAll() {
        for (int k = held.nextSetBit(0); k >= 0; k = held.nextSetBit(k + 1)) {
            send(k, false);
        }
        clear();
    }

    void clear() {
        held.clear();
    }

    void typeText(String text) {
        boolean isolated = false;
        boolean shift = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == 0) {
                continue;
            }
            if (c == '\r') {
                if (i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                c = '\n';
            }
            int idx = UNSHIFTED.indexOf(c);
            boolean shifted = idx < 0;
            if (shifted) {
                idx = SHIFTED.indexOf(c);
            }
            int usage = idx + 4;
            if (idx < 0 || held.get(usage)) {
                continue;
            }
            if (!isolated) {
                sendHeldModifiers(false);
                isolated = true;
            }
            boolean needsShift = shifted ^ (idx < 26 && capsLock);
            if (needsShift != shift) {
                shift = needsShift;
                send(LEFT_SHIFT, shift);
            }
            send(usage, true);
            send(usage, false);
        }
        if (shift) {
            send(LEFT_SHIFT, false);
        }
        if (isolated) {
            sendHeldModifiers(true);
        }
    }

    void ctrlAltDel() {
        // Ne pas relâcher les touches que l'utilisateur maintenait avant le raccourci.
        boolean ctrl = !held.get(LEFT_CTRL) && !held.get(LEFT_CTRL + 4);
        boolean alt = !held.get(LEFT_ALT) && !held.get(LEFT_ALT + 4);
        if (ctrl) {
            send(LEFT_CTRL, true);
        }
        if (alt) {
            send(LEFT_ALT, true);
        }
        boolean delete = held.get(DELETE);
        if (delete) {
            send(DELETE, false);
        }
        send(DELETE, true);
        if (!delete) {
            send(DELETE, false);
        }
        if (alt) {
            send(LEFT_ALT, false);
        }
        if (ctrl) {
            send(LEFT_CTRL, false);
        }
    }

    private void sendHeldModifiers(boolean down) {
        for (int k = LEFT_CTRL; k <= RIGHT_GUI; k++) {
            if (held.get(k)) {
                send(k, down);
            }
        }
    }

    private void send(int usage, boolean down) {
        send.accept(Lo100Wire.keyStateChange(usage, down));
    }
}
