package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.model.HealthReport;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.Window;
import java.lang.reflect.InvocationTargetException;
import java.awt.Image;
import javax.swing.BorderFactory;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

/** Petits utilitaires Swing partagés. */
final class Ui {
    static Color OK = new Color(0x2E7D32);
    static Color WARN = new Color(0xE65100);
    static Color BAD = new Color(0xC62828);
    static Color NEUTRAL = new Color(0x607D8B);

    private Ui() {
    }

    static Color color(HealthReport.Status s) {
        switch (s) {
            case OK:
                return OK;
            case WARNING:
                return WARN;
            case FAILED:
                return BAD;
            default:
                return NEUTRAL;
        }
    }

    static String label(HealthReport.Status s) {
        switch (s) {
            case OK:
                return "OK";
            case WARNING:
                return I18n.f("Avertissement");
            case FAILED:
                return I18n.f("Défaillant");
            case ABSENT:
                return I18n.f("Absent");
            default:
                return I18n.f("Inconnu");
        }
    }

    static JLabel bold(String text) {
        JLabel l = new JLabel(text);
        l.setFont(l.getFont().deriveFont(Font.BOLD));
        return l;
    }

    static JLabel padded(JLabel l, int px) {
        l.setBorder(BorderFactory.createEmptyBorder(px, px, px, px));
        return l;
    }

    /** Exécute sur le thread Swing, tout de suite s'il y est déjà. */
    static void edt(Runnable r) {
        if (SwingUtilities.isEventDispatchThread()) {
            r.run();
        } else {
            SwingUtilities.invokeLater(r);
        }
    }

    static void edtAndWait(Runnable r) {
        if (SwingUtilities.isEventDispatchThread()) {
            r.run();
            return;
        }
        try {
            SwingUtilities.invokeAndWait(r);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    static Window windowOf(Component c) {
        return c == null ? null : c instanceof Window ? (Window) c : SwingUtilities.getWindowAncestor(c);
    }
    static void decorate(Window window) {
        try (java.io.InputStream in = Ui.class.getResourceAsStream("/icons/ilo-renard.png")) {
            if (in != null) {
                Image image = ImageIO.read(in);
                if (window instanceof JFrame) ((JFrame) window).setIconImage(image);
                else if (window instanceof JDialog) ((JDialog) window).setIconImage(image);
            }
        } catch (IOException ignored) {
            // Icon is optional on platforms that do not display window icons.
        }
    }

    static void flatButton(javax.swing.AbstractButton button) {
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.setBorder(BorderFactory.createEmptyBorder(7, 11, 7, 11));
        button.setFocusPainted(false);
    }

    static void section(javax.swing.JComponent component) {
        component.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));
    }

    /** Tableau non éditable à colonnes de texte. */
    static DefaultTableModel readOnlyModel(String... columns) {
        return new DefaultTableModel(columns, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    /** Rend en couleur les cellules d'une colonne selon la ligne ({@code colors[row]}), puis les autres normalement. */
    static final class StatusRenderer extends DefaultTableCellRenderer {
        private static final long serialVersionUID = 1L;
        private final java.util.function.IntFunction<Color> colorOfRow;

        StatusRenderer(java.util.function.IntFunction<Color> colorOfRow) {
            this.colorOfRow = colorOfRow;
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            Color col = colorOfRow.apply(table.convertRowIndexToModel(row));
            if (!isSelected) {
                c.setForeground(col == null ? table.getForeground() : col);
            }
            c.setFont(c.getFont().deriveFont(col == null ? Font.PLAIN : Font.BOLD));
            return c;
        }
    }
}
