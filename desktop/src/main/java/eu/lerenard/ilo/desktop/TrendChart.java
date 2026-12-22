package eu.lerenard.ilo.desktop;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.List;
import javax.swing.JComponent;

/** Courbes compactes des mesures historiques de la flotte. */
final class TrendChart extends JComponent {
    private static final long serialVersionUID = 1L;
    private List<HistoryStore.Sample> samples = List.of();
    TrendChart() { setPreferredSize(new Dimension(560, 220)); }
    void setSamples(List<HistoryStore.Sample> value) { samples = List.copyOf(value); repaint(); }
    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int left = 42, right = getWidth() - 12, top = 14, bottom = getHeight() - 28;
            g.setColor(new Color(225, 229, 234)); g.drawLine(left, bottom, right, bottom); g.drawLine(left, top, left, bottom);
            draw(g, samples, left, right, top, bottom, 0, new Color(195, 72, 48), "°C");
            draw(g, samples, left, right, top, bottom, 1, new Color(45, 105, 175), "W");
            draw(g, samples, left, right, top, bottom, 2, new Color(50, 145, 90), "RPM");
        } finally { g.dispose(); }
    }
    private static void draw(Graphics2D g, List<HistoryStore.Sample> s, int l, int r, int t, int b, int field, Color c, String label) {
        double max = 0;
        for (HistoryStore.Sample x : s) { Double v = get(x, field); if (v != null) max = Math.max(max, v); }
        if (max <= 0 || s.isEmpty()) return;
        g.setColor(c); g.drawString(label, l + 5 + field * 42, t + 12);
        g.setStroke(new BasicStroke(1.7f)); int px = -1, py = -1;
        for (int i = 0; i < s.size(); i++) {
            Double value = get(s.get(i), field); if (value == null) { px = -1; continue; }
            int x = l + (s.size() == 1 ? 0 : (r-l) * i / (s.size()-1));
            int y = b - (int) Math.round((b-t-18) * value / max);
            if (px >= 0) g.drawLine(px, py, x, y); px = x; py = y;
        }
    }
    private static Double get(HistoryStore.Sample s, int field) {
        return field == 0 ? s.temperatureC : field == 1 ? (s.watts == null ? null : s.watts.doubleValue())
                : (s.minFan == null ? null : s.minFan.doubleValue());
    }
}
