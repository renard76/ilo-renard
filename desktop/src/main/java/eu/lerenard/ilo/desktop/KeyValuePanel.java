package eu.lerenard.ilo.desktop;

import java.awt.Color;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import javax.swing.JLabel;
import javax.swing.JPanel;

/** Liste « libellé : valeur » reconstruite à chaque actualisation. */
final class KeyValuePanel extends JPanel {
    private static final long serialVersionUID = 1L;
    private int row;

    KeyValuePanel() {
        super(new GridBagLayout());
    }

    void clear() {
        removeAll();
        row = 0;
    }

    void title(String text) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = row++;
        c.gridwidth = 2;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(row == 1 ? 2 : 14, 4, 4, 4);
        add(Ui.bold(text), c);
    }

    void add(String label, String value) {
        add(label, value, null);
    }

    void add(String label, String value, Color color) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row++;
        c.insets = new Insets(1, 12, 1, 12);
        c.anchor = GridBagConstraints.NORTHWEST;
        c.gridx = 0;
        JLabel l = new JLabel(label);
        l.setForeground(javax.swing.UIManager.getColor("Label.disabledForeground"));
        add(l, c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        JLabel v = new JLabel(value == null || value.isEmpty() ? "—" : value);
        if (color != null) {
            v.setForeground(color);
            v.setFont(v.getFont().deriveFont(java.awt.Font.BOLD));
        }
        add(v, c);
    }

    /** À appeler après les ajouts : pousse le contenu vers le haut et rafraîchit l'affichage. */
    void done() {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row;
        c.weighty = 1;
        c.gridx = 0;
        c.gridwidth = 2;
        add(new JPanel(), c);
        revalidate();
        repaint();
    }
}
