package eu.lerenard.ilo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import java.util.ArrayDeque;
import java.util.Deque;

/** Courbe mémoire bornée de températures et de watts. */
final class TrendView extends View {
    private static final int CAPACITY = 48;
    private final Deque<Double> temperatures = new ArrayDeque<>();
    private final Deque<Double> watts = new ArrayDeque<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    TrendView(Context context) { super(context); setMinimumHeight(SecViews.dp(context, 52)); }
    void add(Double temperature, Double power) {
        if (temperature != null && Double.isFinite(temperature)) add(temperatures, temperature);
        if (power != null && Double.isFinite(power)) add(watts, power);
        invalidate();
    }
    private static void add(Deque<Double> values, double value) {
        if (values.size() == CAPACITY) values.removeFirst();
        values.addLast(value);
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float left = getPaddingLeft(), right = getWidth() - getPaddingRight();
        float top = getPaddingTop(), bottom = getHeight() - getPaddingBottom();
        if (right <= left || bottom <= top) return;
        paint.setStrokeWidth(SecViews.dp(getContext(), 1));
        paint.setColor(SecViews.color(getContext(), SecViews.NEUTRAL));
        canvas.drawLine(left, bottom, right, bottom, paint);
        draw(canvas, temperatures, left, right, top, bottom, SecViews.color(getContext(), SecViews.ACCENT));
        draw(canvas, watts, left, right, top, bottom, SecViews.color(getContext(), SecViews.INFO));
    }
    private void draw(Canvas canvas, Deque<Double> samples, float left, float right, float top, float bottom, int color) {
        if (samples.size() < 2) return;
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        for (double v : samples) { min = Math.min(min, v); max = Math.max(max, v); }
        if (max == min) max = min + 1;
        paint.setColor(color);
        float previousX = left, previousY = bottom;
        int index = 0, count = samples.size();
        for (double value : samples) {
            float x = left + (right - left) * index++ / (count - 1);
            float y = bottom - (float) ((value - min) / (max - min)) * (bottom - top);
            if (index > 1) canvas.drawLine(previousX, previousY, x, y, paint);
            previousX = x; previousY = y;
        }
    }
}
