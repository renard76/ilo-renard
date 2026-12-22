package eu.lerenard.ilo;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.List;

/** Fabrique de vues programmatiques partagée par les écrans de rubrique. */
final class SecViews {
    static final int TEXT = 0xFF1C1B1F;
    static final int TEXT2 = 0xFF5F6368;
    static final int OK = 0xFF2E7D32;
    static final int WARN = 0xFFB26A00;
    static final int BAD = 0xFFC62828;
    static final int NEUTRAL = 0xFF566474;
    static final int INFO = 0xFF1565C0;
    static final int ACCENT = 0xFFC2410C;

    private SecViews() {
    }

    static int color(Context c, int color) {
        int resource = switch (color) {
            case TEXT -> R.color.core_text;
            case TEXT2, NEUTRAL -> R.color.core_text_secondary;
            case ACCENT, INFO -> R.color.core_accent;
            case OK -> R.color.core_power_on;
            case BAD -> R.color.core_power_error;
            case WARN -> R.color.core_caution;
            default -> 0;
        };
        return resource == 0 ? color : c.getColor(resource);
    }

    static int dp(Context c, int dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp,
                c.getResources().getDisplayMetrics()));
    }

    static LinearLayout.LayoutParams matchWrap(Context c, int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(c, topDp);
        return p;
    }

    /** Titre de rubrique. */
    static TextView section(Context c, CharSequence title) {
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextColor(color(c, ACCENT));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            t.setAccessibilityHeading(true);
        }
        t.setPadding(dp(c, 4), dp(c, 18), dp(c, 4), dp(c, 2));
        return t;
    }

    static TextView text(Context c, CharSequence s, int sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color(c, color));
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return t;
    }

    /** Paragraphe d'explication discret. */
    static TextView note(Context c, CharSequence s) {
        TextView t = text(c, s, 13, TEXT2, false);
        t.setPadding(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
        return t;
    }

    /** Carte à coins arrondis, vide, orientation verticale. */
    static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundResource(R.drawable.core_card);
        l.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        l.setLayoutParams(matchWrap(c, 8));
        return l;
    }

    /** Ligne libellé / valeur ; {@code dotColor} 0 = pas de pastille d'état. */
    static View row(Context c, CharSequence label, CharSequence value, int dotColor) {
        View v = LayoutInflater.from(c).inflate(R.layout.sec_row, null, false);
        ((TextView) v.findViewById(R.id.sec_row_label)).setText(label);
        ((TextView) v.findViewById(R.id.sec_row_value)).setText(value);
        View dot = v.findViewById(R.id.sec_row_dot);
        if (dotColor != 0) {
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(color(c, dotColor));
            dot.setBackground(d);
            dot.setVisibility(View.VISIBLE);
        }
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return v;
    }

    static View row(Context c, CharSequence label, CharSequence value) {
        return row(c, label, value, 0);
    }

    static View gauge(Context c, int value, int max, int tint) {
        ProgressBar bar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(max);
        bar.setProgress(value);
        bar.setProgressTintList(ColorStateList.valueOf(color(c, tint == NEUTRAL ? INFO : tint)));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(c.getColor(R.color.core_outline)));
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams params = matchWrap(c, 3);
        params.height = dp(c, 5);
        bar.setLayoutParams(params);
        return bar;
    }

    static Button button(Context c, CharSequence label, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        b.setLayoutParams(matchWrap(c, 6));
        return b;
    }

    static EditText edit(Context c, CharSequence hint, CharSequence value, int inputType) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value);
        e.setInputType(inputType);
        e.setTextColor(color(c, TEXT));
        e.setHintTextColor(color(c, TEXT2));
        e.setSingleLine(!((inputType & android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0));
        e.setLayoutParams(matchWrap(c, 2));
        return e;
    }

    static Spinner spinner(Context c, List<String> labels, int selected) {
        Spinner s = new Spinner(c);
        ArrayAdapter<String> a = new ArrayAdapter<>(c, android.R.layout.simple_spinner_item, labels);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
        if (selected >= 0 && selected < labels.size()) {
            s.setSelection(selected);
        }
        s.setLayoutParams(matchWrap(c, 2));
        return s;
    }

    /** Couleur d'un état matériel : {@code Ok}, {@code Degraded}, {@code Failed}, {@code Not Installed}… */
    static int statusColor(String status) {
        if (status == null) {
            return NEUTRAL;
        }
        String s = status.trim().toLowerCase();
        if (s.isEmpty() || s.equals("n/a") || s.equals("unknown") || s.contains("not installed")
                || s.contains("absent") || s.contains("not present") || s.contains("other")) {
            return NEUTRAL;
        }
        boolean nonCritical = s.contains("non-critical") || s.contains("noncritical");
        if (s.contains("fail") || (s.contains("critical") && !nonCritical) || s.contains("lost")
                || s.contains("error") || s.contains("bad") || s.contains("offline")) {
            return BAD;
        }
        if (s.contains("degrad") || s.contains("caution") || s.contains("warn") || s.contains("not redundant")
                || nonCritical || s.contains("rebuild")) {
            return WARN;
        }
        if (s.equals("ok") || s.contains("good") || s.contains("normal") || s.contains("redundant")
                || s.contains("enabled") || s.contains("present") || s.contains("ready") || s.contains("online")
                || s.equals("on")) {
            return OK;
        }
        return NEUTRAL;
    }

    /** Couleur d'une gravité de journal. */
    static int severityColor(String severity) {
        if (severity == null) {
            return NEUTRAL;
        }
        String s = severity.trim().toLowerCase();
        if (s.startsWith("fail") || s.startsWith("crit")) {
            return BAD;
        }
        if (s.startsWith("caut") || s.startsWith("warn")) {
            return WARN;
        }
        if (s.startsWith("repa")) {
            return OK;
        }
        return INFO;
    }

    /** Durée en minutes sous la forme « 12 j 3 h 05 min ». */
    static String duration(long minutes) {
        long d = minutes / (60 * 24);
        long h = (minutes / 60) % 24;
        long m = minutes % 60;
        StringBuilder b = new StringBuilder();
        if (d > 0) {
            b.append(d).append(" j ");
        }
        if (d > 0 || h > 0) {
            b.append(h).append(" h ");
        }
        b.append(String.format(java.util.Locale.ROOT, "%02d", m)).append(" min");
        return b.toString();
    }
}
