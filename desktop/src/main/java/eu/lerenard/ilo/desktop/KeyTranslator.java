package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.kvm.ConsoleSession;
import java.awt.event.KeyEvent;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Clavier Swing → usages HID. Les caractères imprimables sont envoyés selon la disposition du serveur distant
 * ({@link HostKeyboard}) à partir de {@code keyTyped}, donc indépendamment du clavier local. Les touches non
 * imprimables (flèches, F1–F12, Entrée…) et les combinaisons avec Ctrl/Alt/Win sont envoyées par position, avec les
 * modificateurs tenus au moment de l'appui (Maj/Ctrl/Alt/Win ne sont jamais maintenus seuls sur la machine distante,
 * sauf via les boutons « collants »). Alt Gr n'est jamais transmis comme tel.
 */
public final class KeyTranslator {
    public static final int LEFT_CTRL = 0xE0;
    public static final int LEFT_SHIFT = 0xE1;
    public static final int LEFT_ALT = 0xE2;
    public static final int LEFT_GUI = 0xE3;
    public static final int RIGHT_ALT = 0xE6;
    public static final int ENTER = 0x28;
    public static final int ESCAPE = 0x29;
    public static final int BACKSPACE = 0x2A;
    public static final int TAB = 0x2B;
    public static final int SPACE = 0x2C;
    public static final int CAPS_LOCK = 0x39;
    public static final int F1 = 0x3A;
    public static final int PRINT_SCREEN = 0x46;
    public static final int INSERT = 0x49;
    public static final int HOME = 0x4A;
    public static final int PAGE_UP = 0x4B;
    public static final int DELETE = 0x4C;
    public static final int END = 0x4D;
    public static final int PAGE_DOWN = 0x4E;
    public static final int RIGHT = 0x4F;
    public static final int LEFT = 0x50;
    public static final int DOWN = 0x51;
    public static final int UP = 0x52;

    private static final int MOD_CTRL = 1;
    private static final int MOD_SHIFT = 2;
    private static final int MOD_ALT = 4;
    private static final int MOD_GUI = 8;
    private static final int[] MOD_HID = {LEFT_CTRL, LEFT_SHIFT, LEFT_ALT, LEFT_GUI};

    /** Retours vers l'interface (appelés depuis le thread qui a appelé le traducteur). */
    public interface Listener {
        /** Les modificateurs collants ont été relâchés (après une frappe ou une perte de focus). */
        void stickyReleased();

        /** Le caractère n'a pas de frappe sur la disposition du serveur et n'a pas été envoyé. */
        void unsupported(int codePoint);
    }

    private final ConsoleSession out;
    private final Listener listener;
    private volatile HostKeyboard layout;
    private volatile boolean extended;
    private final Map<Integer, int[]> held = new HashMap<>();
    private final Set<Integer> sticky = new HashSet<>();

    public KeyTranslator(ConsoleSession out, HostKeyboard layout, boolean extended, Listener listener) {
        this.out = out;
        this.layout = layout;
        this.extended = extended;
        this.listener = listener;
    }

    public void setLayout(HostKeyboard layout) {
        this.layout = layout;
    }

    public HostKeyboard layout() {
        return layout;
    }

    public void setExtended(boolean extended) {
        this.extended = extended;
    }

    // ---- événements Swing ------------------------------------------------------------------------------

    public void keyPressed(KeyEvent e) {
        int vk = e.getKeyCode();
        if (isModifierKey(vk)) {
            e.consume();
            return;
        }
        if (held.containsKey(vk)) { // répétition automatique : le serveur répète déjà la touche maintenue
            e.consume();
            return;
        }
        boolean combo = isCombo(e);
        int hid = fixedHid(vk);
        if (hid == 0 && combo) {
            hid = comboHid(vk);
        }
        if (hid == 0) {
            return; // caractère imprimable : traité par keyTyped
        }
        press(vk, hid, modsOf(e));
        e.consume();
    }

    public void keyReleased(KeyEvent e) {
        int[] k = held.remove(e.getKeyCode());
        if (k != null) {
            out.keyUp(k[0]);
            for (int i = 0; i < MOD_HID.length; i++) {
                if ((k[1] & (1 << i)) != 0) {
                    out.keyUp(MOD_HID[i]);
                }
            }
            e.consume();
        } else if (isModifierKey(e.getKeyCode())) {
            e.consume();
        }
    }

    public void keyTyped(KeyEvent e) {
        char c = e.getKeyChar();
        if (c == KeyEvent.CHAR_UNDEFINED) {
            return;
        }
        e.consume();
        if (isCombo(e) || c < 0x20 || c == 0x7f || c == ' ') {
            return;
        }
        sendChar(c);
        releaseSticky();
    }

    // ---- actions de la barre d'outils ------------------------------------------------------------------

    /** Maintient ou relâche un modificateur ({@link #LEFT_CTRL}, {@link #LEFT_ALT}, {@link #LEFT_SHIFT}, {@link #LEFT_GUI}). */
    public void setSticky(int modifierHid, boolean on) {
        if (on) {
            if (sticky.add(modifierHid)) {
                out.keyDown(modifierHid);
            }
        } else if (sticky.remove(modifierHid)) {
            out.keyUp(modifierHid);
        }
    }

    /** Appuie puis relâche une touche (les modificateurs collants s'y appliquent, puis sont relâchés). */
    public void tap(int hid) {
        out.keyDown(hid);
        out.keyUp(hid);
        releaseSticky();
    }

    /** Frappe un texte selon la disposition distante ; les caractères sans frappe sont signalés et ignorés. */
    public void typeText(String text) {
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\r') {
                if (i < text.length() && text.charAt(i) == '\n') {
                    i++;
                }
                cp = '\n';
            }
            if (cp == '\n') {
                tapKey(ENTER);
            } else if (cp == '\t') {
                tapKey(TAB);
            } else if (cp == ' ') {
                tapKey(SPACE);
            } else {
                sendChar(cp);
            }
        }
        releaseSticky();
    }

    /** Relâche toutes les touches (perte de focus, fermeture). */
    public void releaseAll() {
        held.clear();
        boolean hadSticky = !sticky.isEmpty();
        sticky.clear();
        out.releaseAllKeys();
        if (hadSticky) {
            listener.stickyReleased();
        }
    }

    // ---- interne ---------------------------------------------------------------------------------------

    private void press(int vk, int hid, int mods) {
        for (int i = 0; i < MOD_HID.length; i++) {
            if ((mods & (1 << i)) != 0 && !sticky.contains(MOD_HID[i])) {
                out.keyDown(MOD_HID[i]);
            } else {
                mods &= ~(1 << i);
            }
        }
        out.keyDown(hid);
        held.put(vk, new int[] {hid, mods});
        releaseSticky();
    }

    private void tapKey(int hid) {
        out.keyDown(hid);
        out.keyUp(hid);
    }

    private void sendChar(int cp) {
        int stroke = layout.stroke(cp, extended);
        if (stroke == 0) {
            listener.unsupported(cp);
            return;
        }
        int mod = (stroke & HostKeyboard.SHIFT) != 0 ? LEFT_SHIFT : (stroke & HostKeyboard.ALT_GR) != 0 ? RIGHT_ALT : 0;
        if (mod != 0) {
            out.keyDown(mod);
        }
        out.keyDown(stroke & 0xff);
        out.keyUp(stroke & 0xff);
        if (mod != 0) {
            out.keyUp(mod);
        }
    }

    private void releaseSticky() {
        if (sticky.isEmpty()) {
            return;
        }
        for (int m : sticky) {
            out.keyUp(m);
        }
        sticky.clear();
        listener.stickyReleased();
    }

    private static boolean isModifierKey(int vk) {
        return vk == KeyEvent.VK_SHIFT || vk == KeyEvent.VK_CONTROL || vk == KeyEvent.VK_ALT
                || vk == KeyEvent.VK_ALT_GRAPH || vk == KeyEvent.VK_META || vk == KeyEvent.VK_WINDOWS
                || vk == KeyEvent.VK_CAPS_LOCK || vk == KeyEvent.VK_NUM_LOCK;
    }

    /** Ctrl, Alt (hors Alt Gr) ou Win tenu : la frappe est une commande et non un caractère. */
    private static boolean isCombo(KeyEvent e) {
        if (e.isAltGraphDown()) {
            return e.isMetaDown();
        }
        return e.isControlDown() || e.isAltDown() || e.isMetaDown();
    }

    private static int modsOf(KeyEvent e) {
        int m = 0;
        if (!e.isAltGraphDown()) {
            if (e.isControlDown()) {
                m |= MOD_CTRL;
            }
            if (e.isAltDown()) {
                m |= MOD_ALT;
            }
        }
        if (e.isShiftDown()) {
            m |= MOD_SHIFT;
        }
        if (e.isMetaDown()) {
            m |= MOD_GUI;
        }
        return m;
    }

    /** Touches sans caractère (ou dont le caractère est un contrôle) : usage HID fixe. */
    static int fixedHid(int vk) {
        if (vk >= KeyEvent.VK_F1 && vk <= KeyEvent.VK_F12) {
            return F1 + (vk - KeyEvent.VK_F1);
        }
        switch (vk) {
            case KeyEvent.VK_ENTER: return ENTER;
            case KeyEvent.VK_ESCAPE: return ESCAPE;
            case KeyEvent.VK_BACK_SPACE: return BACKSPACE;
            case KeyEvent.VK_TAB: return TAB;
            case KeyEvent.VK_SPACE: return SPACE;
            case KeyEvent.VK_PRINTSCREEN: return PRINT_SCREEN;
            case KeyEvent.VK_SCROLL_LOCK: return 0x47;
            case KeyEvent.VK_PAUSE: return 0x48;
            case KeyEvent.VK_INSERT: return INSERT;
            case KeyEvent.VK_HOME: return HOME;
            case KeyEvent.VK_PAGE_UP: return PAGE_UP;
            case KeyEvent.VK_DELETE: return DELETE;
            case KeyEvent.VK_END: return END;
            case KeyEvent.VK_PAGE_DOWN: return PAGE_DOWN;
            case KeyEvent.VK_RIGHT: case KeyEvent.VK_KP_RIGHT: return RIGHT;
            case KeyEvent.VK_LEFT: case KeyEvent.VK_KP_LEFT: return LEFT;
            case KeyEvent.VK_DOWN: case KeyEvent.VK_KP_DOWN: return DOWN;
            case KeyEvent.VK_UP: case KeyEvent.VK_KP_UP: return UP;
            case KeyEvent.VK_CONTEXT_MENU: return 0x65;
            default: return 0;
        }
    }

    /** Combinaison Ctrl/Alt/Win + touche : les lettres suivent la disposition distante, le reste la position US. */
    private int comboHid(int vk) {
        if (vk >= KeyEvent.VK_A && vk <= KeyEvent.VK_Z) {
            int s = layout.stroke(Character.toLowerCase((char) vk), extended);
            return s != 0 ? s & 0xff : 0x04 + (vk - KeyEvent.VK_A);
        }
        if (vk >= KeyEvent.VK_1 && vk <= KeyEvent.VK_9) {
            return 0x1E + (vk - KeyEvent.VK_1);
        }
        if (vk == KeyEvent.VK_0) {
            return 0x27;
        }
        switch (vk) {
            case KeyEvent.VK_MINUS: return 0x2D;
            case KeyEvent.VK_EQUALS: return 0x2E;
            case KeyEvent.VK_OPEN_BRACKET: return 0x2F;
            case KeyEvent.VK_CLOSE_BRACKET: return 0x30;
            case KeyEvent.VK_BACK_SLASH: return 0x31;
            case KeyEvent.VK_SEMICOLON: return 0x33;
            case KeyEvent.VK_QUOTE: return 0x34;
            case KeyEvent.VK_BACK_QUOTE: return 0x35;
            case KeyEvent.VK_COMMA: return 0x36;
            case KeyEvent.VK_PERIOD: return 0x37;
            case KeyEvent.VK_SLASH: return 0x38;
            default: return 0;
        }
    }
}
