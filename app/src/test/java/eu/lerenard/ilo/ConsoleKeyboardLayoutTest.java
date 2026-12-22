package eu.lerenard.ilo;

import static eu.lerenard.ilo.ConsoleKeyboardLayout.AZERTY;
import static eu.lerenard.ilo.ConsoleKeyboardLayout.QWERTY;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ConsoleKeyboardLayoutTest {
    @Test
    public void azertySendsPhysicalPositionsForLettersDigitsAndPunctuation() {
        assertEquals(0x14, AZERTY.stroke('a', false)); // Q physique
        assertEquals(0x04, AZERTY.stroke('q', false));
        assertEquals(0x1a, AZERTY.stroke('z', false));
        assertEquals(0x33 | ConsoleKeyboardLayout.SHIFT, AZERTY.stroke('M', false));
        assertEquals(0x1f, AZERTY.stroke('é', false));
        assertEquals(0x1f | ConsoleKeyboardLayout.SHIFT, AZERTY.stroke('2', false));
        assertEquals(0x36 | ConsoleKeyboardLayout.SHIFT, AZERTY.stroke('.', false));
        assertEquals(0x2a, AZERTY.stroke('\b', false));
        assertEquals(0x28, AZERTY.stroke('\r', false));
    }

    @Test
    public void unavailableCharactersAreRejectedBeforeTheConsoleCanReceivePartialText() {
        assertTrue(AZERTY.supports("Salut, déjà 12!\r\n", false));
        assertFalse(AZERTY.supports("a@b", false));
        assertEquals(0x27 | ConsoleKeyboardLayout.ALT_GR, AZERTY.stroke('@', true));
        assertTrue(AZERTY.supports("<a@b>", true));
        assertFalse(QWERTY.supports("a🙂b", true));
    }

    @Test
    public void qwertyDoesNotMoveLettersAndDoesNotShiftDigits() {
        assertEquals(0x04, QWERTY.stroke('a', false));
        assertEquals(0x1f, QWERTY.stroke('2', false));
        assertEquals(0x1f | ConsoleKeyboardLayout.SHIFT, QWERTY.stroke('@', false));
    }
}
