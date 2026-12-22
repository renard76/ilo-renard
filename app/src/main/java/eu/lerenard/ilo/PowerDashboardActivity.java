package eu.lerenard.ilo;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayDeque;

/** Shared watt display and short, non-persistent trend for the power dashboards. */
abstract class PowerDashboardActivity extends SecBaseActivity {
    private static final int MAX_SAMPLES = 12;

    final DashboardPower meter = new DashboardPower();
    private final ArrayDeque<Point> points = new ArrayDeque<>(MAX_SAMPLES);
    private long visibleSince = Long.MAX_VALUE;
    private long lastSample;
    private boolean trendUsesAverage;
    private LinearLayout trendPanel;

    @Override
    protected void onStart() {
        visibleSince = SystemClock.elapsedRealtimeNanos();
        super.onStart();
    }

    @Override
    protected void onStop() {
        super.onStop();
        visibleSince = Long.MAX_VALUE;
        points.clear();
        if (trendPanel != null) {
            trendPanel.setVisibility(View.GONE);
            trendPanel = null;
        }
    }

    final void renderPower(LinearLayout card, DashboardPower.Sample sample) {
        trendPanel = null;
        boolean average = sample.present() == null && sample.average() != null;
        Integer headline = average ? sample.average() : sample.present();
        if (sample.at() >= visibleSince && sample.at() > lastSample) {
            lastSample = sample.at();
            if (headline == null || trendUsesAverage != average) {
                points.clear();
            }
            trendUsesAverage = average;
            if (headline != null) {
                if (points.size() == MAX_SAMPLES) {
                    points.removeFirst();
                }
                points.addLast(new Point(sample.at(), headline));
            }
        }
        if (headline != null) {
            TextView value = SecViews.text(this, watts(headline), 32, SecViews.ACCENT, true);
            value.setPadding(0, SecViews.dp(this, 3), 0, 0);
            card.addView(value);
            card.addView(SecViews.note(this, getString(average ? R.string.sec_watt_average : R.string.sec_watt_present)));
        }
        if (sample.present() == null) {
            card.addView(SecViews.row(this, getString(R.string.sec_watt_present),
                    getString(R.string.sec_watt_unavailable)));
        }
        addStat(card, R.string.sec_watt_minimum, sample.minimum());
        if (!average) {
            addStat(card, R.string.sec_watt_average, sample.average());
        }
        addStat(card, R.string.sec_watt_maximum, sample.maximum());
        if (sample.cap().equalsIgnoreCase("OFF") || sample.cap().equals("0")) {
            card.addView(SecViews.row(this, getString(R.string.sec_power_cap), getString(R.string.sec_watt_cap_off)));
        } else {
            try {
                int cap = Integer.parseInt(sample.cap());
                if (cap > 0) {
                    addStat(card, R.string.sec_power_cap, cap);
                }
            } catch (NumberFormatException ignored) {
                // No numeric setting was reported.
            }
        }
        if (headline != null && points.size() > 1) {
            String title = getString(average ? R.string.sec_watt_average : R.string.sec_watt_present);
            trendPanel = new LinearLayout(this);
            trendPanel.setOrientation(LinearLayout.VERTICAL);
            trendPanel.addView(SecViews.note(this, getString(R.string.sec_watt_trend, title)));
            Trend chart = new Trend();
            chart.setContentDescription(getResources().getQuantityString(R.plurals.sec_watt_trend_range,
                    points.size(), watts(points.getFirst().watts()), watts(points.getLast().watts()), points.size()));
            LinearLayout.LayoutParams params = SecViews.matchWrap(this, 2);
            params.height = SecViews.dp(this, 72);
            trendPanel.addView(chart, params);
            card.addView(trendPanel);
        }
    }

    private void addStat(LinearLayout card, int label, Integer value) {
        if (value != null) {
            card.addView(SecViews.row(this, getString(label), watts(value)));
        }
    }

    private String watts(int value) {
        return getString(R.string.sec_watt_value, value);
    }

    private record Point(long at, int watts) {}

    private final class Trend extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float inset = SecViews.dp(PowerDashboardActivity.this, 4);
        private final int line = getColor(R.color.core_accent);
        private final int grid = getColor(R.color.core_outline);

        Trend() {
            super(PowerDashboardActivity.this);
            paint.setStrokeWidth(SecViews.dp(PowerDashboardActivity.this, 2));
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (points.size() < 2) {
                return;
            }
            Point first = points.getFirst();
            long duration = points.getLast().at() - first.at();
            float w = getWidth() - 2 * inset;
            float h = getHeight() - 2 * inset;
            int min = first.watts();
            int max = min;
            for (Point point : points) {
                min = Math.min(min, point.watts());
                max = Math.max(max, point.watts());
            }
            paint.setColor(grid);
            canvas.drawLine(inset, inset + h, inset + w, inset + h, paint);
            paint.setColor(line);
            float prevX = inset;
            float prevY = inset;
            boolean firstPoint = true;
            for (Point point : points) {
                float x = inset + w * ((float) (point.at() - first.at()) / duration);
                float y = inset + (max == min ? h / 2 : h * (max - point.watts()) / (max - min));
                if (!firstPoint) {
                    canvas.drawLine(prevX, prevY, x, y, paint);
                }
                canvas.drawCircle(x, y, inset / 2, paint);
                prevX = x;
                prevY = y;
                firstPoint = false;
            }
        }
    }
}
