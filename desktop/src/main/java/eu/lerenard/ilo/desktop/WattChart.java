package eu.lerenard.ilo.desktop;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.swing.JComponent;

/** Courbe de la consommation (watts) sur l'historique de la session. */
final class WattChart extends JComponent {
    private static final long serialVersionUID = 1L;
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm:ss");
    private List<PowerHistory.Sample> samples = Collections.emptyList();

    WattChart() {
        setPreferredSize(new Dimension(520, 220));
        setMinimumSize(new Dimension(200, 120));
    }

    void setSamples(List<PowerHistory.Sample> s) {
        samples = new ArrayList<>(s);
        repaint();
    }

    /** Valeur haute de l'axe : multiple « rond » au-dessus du maximum. */
    static int axisMax(int maxWatts) {
        int step = maxWatts <= 100 ? 20 : maxWatts <= 500 ? 100 : 200;
        return Math.max(step, ((maxWatts + step - 1) / step) * step);
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        try {
            g.setColor(javax.swing.UIManager.getColor("Panel.background") == null ? getBackground()
                    : javax.swing.UIManager.getColor("Panel.background"));
            g.fillRect(0, 0, getWidth(), getHeight());
            FontMetrics fm = g.getFontMetrics();
            int left = fm.stringWidth("0000 W") + 8;
            int right = 12;
            int top = 10;
            int bottom = fm.getHeight() + 8;
            int w = getWidth() - left - right;
            int h = getHeight() - top - bottom;
            if (w < 20 || h < 20) {
                return;
            }
            if (samples.size() < 2) {
                Color text = javax.swing.UIManager.getColor("Label.foreground");
                g.setColor(text == null ? Color.GRAY : text);
                String t = samples.isEmpty() ? I18n.t("app.chart.no_samples") : I18n.t("app.chart.one_sample");
                g.drawString(t, left + (w - fm.stringWidth(t)) / 2, top + h / 2);
                return;
            }
            int max = 0;
            for (PowerHistory.Sample s : samples) {
                max = Math.max(max, s.watts);
            }
            int axis = axisMax(max);
            long t0 = samples.get(0).timeMillis;
            long t1 = samples.get(samples.size() - 1).timeMillis;
            long span = Math.max(1, t1 - t0);
            g.setStroke(new BasicStroke(1f));
            for (int i = 0; i <= 4; i++) {
                int y = top + h - h * i / 4;
                Color grid = javax.swing.UIManager.getColor("Chart.gridColor");
                g.setColor(grid == null ? new Color(0, 0, 0, 40) : grid);
                g.drawLine(left, y, left + w, y);
                Color text = javax.swing.UIManager.getColor("Label.foreground");
                g.setColor(text == null ? Color.GRAY : text);
                String label = (axis * i / 4) + " W";
                g.drawString(label, left - 6 - fm.stringWidth(label), y + fm.getAscent() / 2 - 1);
            }
            Color text = javax.swing.UIManager.getColor("Label.foreground");
            g.setColor(text == null ? Color.GRAY : text);
            g.drawString(time(t0), left, top + h + fm.getAscent() + 4);
            String end = time(t1);
            g.drawString(end, left + w - fm.stringWidth(end), top + h + fm.getAscent() + 4);
            g.setColor(new Color(0x1565C0));
            g.setStroke(new BasicStroke(2f));
            int px = 0;
            int py = 0;
            for (int i = 0; i < samples.size(); i++) {
                PowerHistory.Sample s = samples.get(i);
                int x = left + (int) ((s.timeMillis - t0) * w / span);
                int y = top + h - (int) ((long) s.watts * h / axis);
                if (i > 0) {
                    g.drawLine(px, py, x, y);
                }
                px = x;
                py = y;
            }
        } finally {
            g.dispose();
        }
    }

    private static String time(long millis) {
        return HM.format(LocalTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault()));
    }
}
