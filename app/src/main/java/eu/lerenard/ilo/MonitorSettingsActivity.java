package eu.lerenard.ilo;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.content.pm.PackageManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.Toast;
import java.util.Arrays;

/** Réglages explicites de la surveillance périodique. */
public final class MonitorSettingsActivity extends Activity {
    private static final int REQUEST_NOTIFICATIONS = 41;
    private Switch enabled;
    private EditText threshold;
    private android.widget.Spinner interval;
    private boolean awaitingPermission;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.monitor_settings_title);
        android.content.SharedPreferences prefs = getSharedPreferences(MonitorJob.PREFS, MODE_PRIVATE);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(SecViews.dp(this, 16), SecViews.dp(this, 12), SecViews.dp(this, 16), SecViews.dp(this, 12));
        root.addView(SecViews.section(this, getString(R.string.monitor_settings_title)));
        enabled = new Switch(this); enabled.setText(R.string.monitor_enabled);
        enabled.setChecked(prefs.getBoolean(MonitorJob.ENABLED, false));
        root.addView(enabled);
        root.addView(SecViews.note(this, getString(R.string.monitor_settings_explanation)));
        root.addView(SecViews.text(this, getString(R.string.monitor_threshold), 15, SecViews.TEXT, true));
        threshold = SecViews.edit(this, getString(R.string.monitor_threshold_hint),
                Float.toString(prefs.getFloat(MonitorJob.THRESHOLD, 80f)), android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        root.addView(threshold);
        root.addView(SecViews.text(this, getString(R.string.monitor_interval), 15, SecViews.TEXT, true));
        interval = SecViews.spinner(this, Arrays.asList("15", "30", "60"), index(prefs.getInt(MonitorJob.INTERVAL, 15)));
        root.addView(interval);
        root.addView(SecViews.button(this, getString(R.string.monitor_save), v -> save()));
        setContentView(root);
    }
    private static int index(int value) { return value >= 60 ? 2 : value >= 30 ? 1 : 0; }
    private void save() {
        final boolean requested = enabled.isChecked();
        float value;
        try { value = Float.parseFloat(threshold.getText().toString().trim()); }
        catch (NumberFormatException e) { threshold.setError(getString(R.string.monitor_invalid_threshold)); return; }
        if (!(value > 0 && value <= 200)) { threshold.setError(getString(R.string.monitor_invalid_threshold)); return; }
        int minutes = new int[] {15, 30, 60}[interval.getSelectedItemPosition()];
        if (requested && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            awaitingPermission = true;
            requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
            return;
        }
        persist(requested, value, minutes);
    }
    private void persist(boolean active, float value, int minutes) {
        getSharedPreferences(MonitorJob.PREFS, MODE_PRIVATE).edit().putBoolean(MonitorJob.ENABLED, active)
                .putFloat(MonitorJob.THRESHOLD, value).putInt(MonitorJob.INTERVAL, minutes).apply();
        MonitorJob.schedule(this);
        if (active && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            Toast.makeText(this, R.string.monitor_permission_denied, Toast.LENGTH_LONG).show();
        finish();
    }
    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_NOTIFICATIONS && awaitingPermission) {
            awaitingPermission = false;
            boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                persist(true, parseThreshold(), new int[] {15, 30, 60}[interval.getSelectedItemPosition()]);
            } else {
                enabled.setChecked(false);
                getSharedPreferences(MonitorJob.PREFS, MODE_PRIVATE).edit().putBoolean(MonitorJob.ENABLED, false)
                        .putFloat(MonitorJob.THRESHOLD, parseThreshold())
                        .putInt(MonitorJob.INTERVAL, new int[] {15, 30, 60}[interval.getSelectedItemPosition()]).apply();
                MonitorJob.schedule(this);
                new android.app.AlertDialog.Builder(this).setMessage(R.string.monitor_permission_denied)
                        .setPositiveButton(R.string.core_confirm, null).show();
            }
        }
    }
    private float parseThreshold() {
        try { return Float.parseFloat(threshold.getText().toString().trim()); }
        catch (NumberFormatException e) { return 80f; }
    }
}
