package eu.lerenard.ilo;

import android.view.KeyEvent;

/** Conversion des codes Android vers les usages HID clavier (page 0x07, HID Usage Tables 1.12). */
final class CoreHidKeys {
    static final int ENTER = 0x28;
    static final int ESCAPE = 0x29;
    static final int BACKSPACE = 0x2A;
    static final int TAB = 0x2B;
    static final int SPACE = 0x2C;
    static final int F1 = 0x3A;
    static final int INSERT = 0x49;
    static final int HOME = 0x4A;
    static final int PAGE_UP = 0x4B;
    static final int DELETE = 0x4C;
    static final int END = 0x4D;
    static final int PAGE_DOWN = 0x4E;
    static final int RIGHT = 0x4F;
    static final int LEFT = 0x50;
    static final int DOWN = 0x51;
    static final int UP = 0x52;
    static final int LEFT_CTRL = 0xE0;
    static final int LEFT_SHIFT = 0xE1;
    static final int LEFT_ALT = 0xE2;
    static final int LEFT_GUI = 0xE3;
    static final int RIGHT_SHIFT = 0xE5;
    static final int RIGHT_ALT = 0xE6;

    private CoreHidKeys() {
    }

    static boolean isModifier(int hid) {
        return hid >= 0xE0 && hid <= 0xE7;
    }

    /** Usage HID de {@code keyCode}, ou 0 si la touche n'a pas d'équivalent. */
    static int fromKeyCode(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_A && keyCode <= KeyEvent.KEYCODE_Z) {
            return 0x04 + (keyCode - KeyEvent.KEYCODE_A);
        }
        if (keyCode >= KeyEvent.KEYCODE_1 && keyCode <= KeyEvent.KEYCODE_9) {
            return 0x1E + (keyCode - KeyEvent.KEYCODE_1);
        }
        if (keyCode == KeyEvent.KEYCODE_0) {
            return 0x27;
        }
        if (keyCode >= KeyEvent.KEYCODE_F1 && keyCode <= KeyEvent.KEYCODE_F12) {
            return F1 + (keyCode - KeyEvent.KEYCODE_F1);
        }
        if (keyCode >= KeyEvent.KEYCODE_NUMPAD_1 && keyCode <= KeyEvent.KEYCODE_NUMPAD_9) {
            return 0x59 + (keyCode - KeyEvent.KEYCODE_NUMPAD_1);
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_ENTER: return ENTER;
            case KeyEvent.KEYCODE_ESCAPE: return ESCAPE;
            case KeyEvent.KEYCODE_DEL: return BACKSPACE;
            case KeyEvent.KEYCODE_TAB: return TAB;
            case KeyEvent.KEYCODE_SPACE: return SPACE;
            case KeyEvent.KEYCODE_MINUS: return 0x2D;
            case KeyEvent.KEYCODE_EQUALS: return 0x2E;
            case KeyEvent.KEYCODE_LEFT_BRACKET: return 0x2F;
            case KeyEvent.KEYCODE_RIGHT_BRACKET: return 0x30;
            case KeyEvent.KEYCODE_BACKSLASH: return 0x31;
            case KeyEvent.KEYCODE_SEMICOLON: return 0x33;
            case KeyEvent.KEYCODE_APOSTROPHE: return 0x34;
            case KeyEvent.KEYCODE_GRAVE: return 0x35;
            case KeyEvent.KEYCODE_COMMA: return 0x36;
            case KeyEvent.KEYCODE_PERIOD: return 0x37;
            case KeyEvent.KEYCODE_SLASH: return 0x38;
            case KeyEvent.KEYCODE_CAPS_LOCK: return 0x39;
            case KeyEvent.KEYCODE_SYSRQ: return 0x46;
            case KeyEvent.KEYCODE_SCROLL_LOCK: return 0x47;
            case KeyEvent.KEYCODE_BREAK: return 0x48;
            case KeyEvent.KEYCODE_INSERT: return INSERT;
            case KeyEvent.KEYCODE_MOVE_HOME: return HOME;
            case KeyEvent.KEYCODE_PAGE_UP: return PAGE_UP;
            case KeyEvent.KEYCODE_FORWARD_DEL: return DELETE;
            case KeyEvent.KEYCODE_MOVE_END: return END;
            case KeyEvent.KEYCODE_PAGE_DOWN: return PAGE_DOWN;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return RIGHT;
            case KeyEvent.KEYCODE_DPAD_LEFT: return LEFT;
            case KeyEvent.KEYCODE_DPAD_DOWN: return DOWN;
            case KeyEvent.KEYCODE_DPAD_UP: return UP;
            case KeyEvent.KEYCODE_NUM_LOCK: return 0x53;
            case KeyEvent.KEYCODE_NUMPAD_DIVIDE: return 0x54;
            case KeyEvent.KEYCODE_NUMPAD_MULTIPLY: return 0x55;
            case KeyEvent.KEYCODE_NUMPAD_SUBTRACT: return 0x56;
            case KeyEvent.KEYCODE_NUMPAD_ADD: return 0x57;
            case KeyEvent.KEYCODE_NUMPAD_ENTER: return 0x58;
            case KeyEvent.KEYCODE_NUMPAD_0: return 0x62;
            case KeyEvent.KEYCODE_NUMPAD_DOT: return 0x63;
            case KeyEvent.KEYCODE_MENU: return 0x65;
            case KeyEvent.KEYCODE_CTRL_LEFT: return LEFT_CTRL;
            case KeyEvent.KEYCODE_SHIFT_LEFT: return LEFT_SHIFT;
            case KeyEvent.KEYCODE_ALT_LEFT: return LEFT_ALT;
            case KeyEvent.KEYCODE_META_LEFT: return LEFT_GUI;
            case KeyEvent.KEYCODE_CTRL_RIGHT: return 0xE4;
            case KeyEvent.KEYCODE_SHIFT_RIGHT: return RIGHT_SHIFT;
            case KeyEvent.KEYCODE_ALT_RIGHT: return RIGHT_ALT;
            case KeyEvent.KEYCODE_META_RIGHT: return 0xE7;
            default: return 0;
        }
    }
}
