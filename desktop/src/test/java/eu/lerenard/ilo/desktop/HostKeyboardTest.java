package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class HostKeyboardTest {
    @Test
    public void azertyLettersFollowTheFrenchLayout() {
        HostKeyboard k = HostKeyboard.AZERTY;
        assertEquals(0x14, k.stroke('a', false)); // la touche A française est à la position Q américaine
        assertEquals(0x14 | HostKeyboard.SHIFT, k.stroke('A', false));
        assertEquals(0x10, k.stroke(',', false)); // virgule sur la touche M américaine
        assertEquals(0x33, k.stroke('m', false));
        assertEquals(0x1e, k.stroke('&', false));
        assertEquals(0x1e | HostKeyboard.SHIFT, k.stroke('1', false));
    }

    @Test
    public void azertyAltGrCharactersNeedExtendedKeyboard() {
        HostKeyboard k = HostKeyboard.AZERTY;
        assertEquals(0, k.stroke('@', false));
        assertEquals(0x27 | HostKeyboard.ALT_GR, k.stroke('@', true));
        assertEquals(0x08 | HostKeyboard.ALT_GR, k.stroke('€', true));
        assertEquals(0x64, k.stroke('<', true));
        assertEquals(0x64 | HostKeyboard.SHIFT, k.stroke('>', true));
    }

    @Test
    public void qwertyUsesTheUsLayout() {
        HostKeyboard k = HostKeyboard.QWERTY;
        assertEquals(0x04, k.stroke('a', false));
        assertEquals(0x1f | HostKeyboard.SHIFT, k.stroke('@', false));
        assertEquals(0, k.stroke('é', true));
    }

    @Test
    public void parseFallsBackToAzerty() {
        assertEquals(HostKeyboard.QWERTY, HostKeyboard.parse(" qwerty "));
        assertEquals(HostKeyboard.AZERTY, HostKeyboard.parse(null));
        assertEquals(HostKeyboard.AZERTY, HostKeyboard.parse("dvorak"));
    }
}
