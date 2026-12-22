package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import eu.lerenard.ilo.core.kvm.ConsoleSession;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.swing.JPanel;
import org.junit.Before;
import org.junit.Test;

public class KeyTranslatorTest {
    private static final class Recorder implements ConsoleSession {
        final List<String> ev = new ArrayList<>();

        @Override
        public void keyDown(int h) {
            ev.add(String.format("D%02X", h));
        }

        @Override
        public void keyUp(int h) {
            ev.add(String.format("U%02X", h));
        }

        @Override
        public void releaseAllKeys() {
            ev.add("RELEASE_ALL");
        }

        @Override
        public void typeText(String text) {
            ev.add("TEXT");
        }

        @Override
        public void mouseMove(int dx, int dy) {
        }

        @Override
        public void mouseButton(int b, boolean d) {
        }

        @Override
        public void ctrlAltDel() {
        }

        @Override
        public void refresh() {
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public void close() {
        }
    }

    private final JPanel source = new JPanel();
    private Recorder out;
    private KeyTranslator kt;
    private int stickyReleased;
    private final List<Integer> unsupported = new ArrayList<>();

    @Before
    public void setUp() {
        out = new Recorder();
        kt = new KeyTranslator(out, HostKeyboard.AZERTY, true, new KeyTranslator.Listener() {
            @Override
            public void stickyReleased() {
                stickyReleased++;
            }

            @Override
            public void unsupported(int cp) {
                unsupported.add(cp);
            }
        });
    }

    private KeyEvent pressed(int vk, int mods) {
        return new KeyEvent(source, KeyEvent.KEY_PRESSED, 0L, mods, vk, KeyEvent.CHAR_UNDEFINED);
    }

    private KeyEvent released(int vk, int mods) {
        return new KeyEvent(source, KeyEvent.KEY_RELEASED, 0L, mods, vk, KeyEvent.CHAR_UNDEFINED);
    }

    private KeyEvent typed(char c, int mods) {
        return new KeyEvent(source, KeyEvent.KEY_TYPED, 0L, mods, KeyEvent.VK_UNDEFINED, c);
    }

    @Test
    public void typedCharactersFollowTheRemoteLayoutNotTheLocalOne() {
        kt.keyTyped(typed('a', 0));
        kt.keyTyped(typed('A', InputEvent.SHIFT_DOWN_MASK));
        assertEquals(Arrays.asList("D14", "U14", "DE1", "D14", "U14", "UE1"), out.ev);
    }

    @Test
    public void plainLetterPressSendsNothingAndIsLeftToKeyTyped() {
        KeyEvent e = pressed(KeyEvent.VK_A, 0);
        kt.keyPressed(e);
        assertTrue(out.ev.isEmpty());
        assertFalse(e.isConsumed());
    }

    @Test
    public void controlLetterUsesTheRemoteLayoutPosition() {
        kt.keyPressed(pressed(KeyEvent.VK_A, InputEvent.CTRL_DOWN_MASK));
        kt.keyTyped(typed('\u0001', InputEvent.CTRL_DOWN_MASK));
        kt.keyReleased(released(KeyEvent.VK_A, 0));
        assertEquals(Arrays.asList("DE0", "D14", "U14", "UE0"), out.ev);
    }

    @Test
    public void autoRepeatIsNotResent() {
        kt.keyPressed(pressed(KeyEvent.VK_RIGHT, 0));
        kt.keyPressed(pressed(KeyEvent.VK_RIGHT, 0));
        kt.keyReleased(released(KeyEvent.VK_RIGHT, 0));
        assertEquals(Arrays.asList("D4F", "U4F"), out.ev);
    }

    @Test
    public void shiftArrowHoldsShiftAroundTheKey() {
        kt.keyPressed(pressed(KeyEvent.VK_LEFT, InputEvent.SHIFT_DOWN_MASK));
        kt.keyReleased(released(KeyEvent.VK_LEFT, InputEvent.SHIFT_DOWN_MASK));
        assertEquals(Arrays.asList("DE1", "D50", "U50", "UE1"), out.ev);
    }

    @Test
    public void bareModifiersAreNeverForwarded() {
        kt.keyPressed(pressed(KeyEvent.VK_SHIFT, InputEvent.SHIFT_DOWN_MASK));
        kt.keyPressed(pressed(KeyEvent.VK_CONTROL, InputEvent.CTRL_DOWN_MASK));
        kt.keyPressed(pressed(KeyEvent.VK_ALT_GRAPH, InputEvent.ALT_GRAPH_DOWN_MASK));
        kt.keyReleased(released(KeyEvent.VK_SHIFT, 0));
        assertTrue(out.ev.isEmpty());
    }

    @Test
    public void altGrCharacterIsTypedAsACharacterNotAsCtrlAlt() {
        int altGr = InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK | InputEvent.ALT_GRAPH_DOWN_MASK;
        kt.keyTyped(typed('@', altGr));
        assertEquals(Arrays.asList("DE6", "D27", "U27", "UE6"), out.ev);
    }

    @Test
    public void characterWithoutRemoteKeyIsReportedAndNotSent() {
        kt.setLayout(HostKeyboard.QWERTY);
        kt.keyTyped(typed('é', 0));
        assertTrue(out.ev.isEmpty());
        assertEquals(Arrays.asList((int) 'é'), unsupported);
    }

    @Test
    public void stickyControlAppliesToTheNextKeyThenIsReleased() {
        kt.setSticky(KeyTranslator.LEFT_CTRL, true);
        kt.keyTyped(typed('c', 0));
        assertEquals(Arrays.asList("DE0", "D06", "U06", "UE0"), out.ev);
        assertEquals(1, stickyReleased);
    }

    @Test
    public void focusLossReleasesEverythingAndLaterReleaseIsSilent() {
        kt.keyPressed(pressed(KeyEvent.VK_RIGHT, 0));
        kt.setSticky(KeyTranslator.LEFT_ALT, true);
        out.ev.clear();
        kt.releaseAll();
        assertEquals(Arrays.asList("RELEASE_ALL"), out.ev);
        assertEquals(1, stickyReleased);
        kt.keyReleased(released(KeyEvent.VK_RIGHT, 0));
        assertEquals(Arrays.asList("RELEASE_ALL"), out.ev);
    }

    @Test
    public void spaceAndEnterComeFromKeyPressNotFromTheirTypedCharacter() {
        kt.keyPressed(pressed(KeyEvent.VK_SPACE, 0));
        kt.keyTyped(typed(' ', 0));
        kt.keyReleased(released(KeyEvent.VK_SPACE, 0));
        kt.keyPressed(pressed(KeyEvent.VK_ENTER, 0));
        kt.keyTyped(typed('\n', 0));
        kt.keyReleased(released(KeyEvent.VK_ENTER, 0));
        assertEquals(Arrays.asList("D2C", "U2C", "D28", "U28"), out.ev);
    }

    @Test
    public void typeTextHandlesShiftNewlinesAndUnsupported() {
        kt.setLayout(HostKeyboard.QWERTY);
        kt.typeText("Hi\r\n\u00e9!");
        assertEquals(Arrays.asList("DE1", "D0B", "U0B", "UE1", "D0C", "U0C", "D28", "U28",
                "DE1", "D1E", "U1E", "UE1"), out.ev);
        assertEquals(Arrays.asList((int) 'é'), unsupported);
    }
}
