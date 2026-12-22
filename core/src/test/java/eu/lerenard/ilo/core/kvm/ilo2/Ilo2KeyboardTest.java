package eu.lerenard.ilo.core.kvm.ilo2;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Séquences attendues d'après la table de l'applet (cim.translate_key / translate_special_key). */
public class Ilo2KeyboardTest {
    private static final int SHIFT = 0xE1;
    private static final int CTRL = 0xE0;
    private static final int ALT = 0xE2;

    @Test
    public void printableCharactersUseUsLayout() {
        Ilo2Keyboard k = new Ilo2Keyboard();
        assertEquals("a", k.keyDown(0x04));
        assertEquals("1", k.keyDown(0x1E));
        assertEquals("0", k.keyDown(0x27));
        assertEquals(" ", k.keyDown(0x2C));
        assertEquals("-", k.keyDown(0x2D));
        k.keyDown(SHIFT);
        assertEquals("A", k.keyDown(0x04));
        assertEquals("!", k.keyDown(0x1E));
        assertEquals("_", k.keyDown(0x2D));
        assertEquals("?", k.keyDown(0x38));
        k.keyUp(SHIFT);
        assertEquals("a", k.keyDown(0x04));
    }

    @Test
    public void modifiersPrefixSpecialKeysAndAltPrefixesCharacters() {
        Ilo2Keyboard k = new Ilo2Keyboard();
        assertEquals("\u001b[A", k.keyDown(0x52));
        k.keyDown(SHIFT);
        assertEquals("\u001b[3\u001b[A", k.keyDown(0x52));
        k.keyUp(SHIFT);
        k.keyDown(CTRL);
        assertEquals("\u001b[2\u001b[H", k.keyDown(0x4A));
        assertEquals("\u0003", k.keyDown(0x06)); // Ctrl+C
        k.keyUp(CTRL);
        k.keyDown(ALT);
        assertEquals("\u001b[1x", k.keyDown(0x1B));
        assertEquals("\u001b[1\u001b[F", k.keyDown(0x4D));
        k.reset();
        assertEquals("x", k.keyDown(0x1B));
    }

    @Test
    public void enterBackspaceTabEscapeDeleteFunctionKeys() {
        Ilo2Keyboard k = new Ilo2Keyboard();
        assertEquals("\r", k.keyDown(0x28));
        assertEquals("\b", k.keyDown(0x2A));
        assertEquals("\t", k.keyDown(0x2B));
        assertEquals("\u001b", k.keyDown(0x29));
        assertEquals("\u007f", k.keyDown(0x4C));
        assertEquals("\u001b[M", k.keyDown(0x3A)); // F1
        assertEquals("\u001b[X", k.keyDown(0x45)); // F12
        k.keyDown(SHIFT);
        assertEquals("\u001b[3\r", k.keyDown(0x28));
        assertEquals("\u001b[Y", k.keyDown(0x3A)); // Maj+F1
        k.keyUp(SHIFT);
        k.keyDown(CTRL);
        assertEquals("\n", k.keyDown(0x28));
        assertEquals("\u007f", k.keyDown(0x2A));
        k.keyUp(CTRL);
    }

    @Test
    public void ctrlAltDeleteIsADedicatedMessage() {
        Ilo2Keyboard k = new Ilo2Keyboard();
        k.keyDown(CTRL);
        k.keyDown(ALT);
        assertEquals("\u001b[2\u001b[\u007f", k.keyDown(0x4C));
    }

    @Test
    public void unsupportedKeysAndModifiersSendNothing() {
        Ilo2Keyboard k = new Ilo2Keyboard();
        assertEquals("", k.keyDown(SHIFT));
        assertEquals("", k.keyDown(0xE3)); // Windows
        assertEquals("", k.keyDown(0x39)); // Verr. maj.
        assertEquals("", k.keyDown(0x46)); // Impr. écran
        assertEquals("", k.keyDown(0x00));
    }

    @Test
    public void textKeepsAsciiOnly() {
        assertEquals("ls -l\r\t", Ilo2Keyboard.textBytes("ls -l\n\t\u00ff\u20ac"));
    }
}
