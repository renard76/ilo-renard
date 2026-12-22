package eu.lerenard.ilo;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.model.HealthReport;
import eu.lerenard.ilo.core.lo100.Lo100Status;
import eu.lerenard.ilo.core.lo100.SensorReading;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.util.List;
import java.util.concurrent.Future;

/** Surveillance périodique, exclusivement en lecture seule. */
public final class MonitorJob extends JobService {
    static final int JOB_ID = 71904;
    static final String PREFS = "ilo_monitor";
    static final String ENABLED = "enabled";
    static final String INTERVAL = "interval_minutes";
    static final String THRESHOLD = "temperature_limit";
    private static final String CHANNEL = "server_alerts";
    private boolean running;

    static void schedule(Context context) {
        android.app.job.JobScheduler scheduler = (android.app.job.JobScheduler) context.getSystemService(JOB_SCHEDULER_SERVICE);
        android.content.SharedPreferences prefs = context.getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean(ENABLED, false)) { scheduler.cancel(JOB_ID); return; }
        long minutes = Math.max(15, prefs.getInt(INTERVAL, 15));
        android.app.job.JobInfo info = new android.app.job.JobInfo.Builder(JOB_ID,
                new android.content.ComponentName(context, MonitorJob.class))
                .setPeriodic(minutes * 60_000L).setPersisted(true).build();
        scheduler.schedule(info);
    }
    @Override public boolean onStartJob(JobParameters params) {
        if (running) return false;
        running = true;
        IloApp.get().executor().execute(() -> {
            scan();
            running = false;
            jobFinished(params, false);
        });
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) { running = false; return true; }

    private void scan() {
        android.content.SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean(ENABLED, false)) return;
        createChannel();
        double threshold = prefs.getFloat(THRESHOLD, 80f);
        for (IloServer s : IloApp.get().store().all()) {
            try {
                Future<AlertRules.State> future = IloApp.get().executorFor(s.id).submit(() -> read(s));
                AlertRules.State current = future.get();
                AlertRules.State previous = load(prefs, s.id);
                AlertRules.Result result = AlertRules.evaluate(previous, current, threshold);
                save(prefs, s.id, result.state);
                if (!result.alerts.isEmpty() && notificationsAllowed()) {
                    List<String> messages = render(result.alerts);
                    NotificationCompat.InboxStyle style = new NotificationCompat.InboxStyle().setBigContentTitle(s.name);
                    for (String line : messages) style.addLine(line);
                    Notification n = new NotificationCompat.Builder(this, CHANNEL)
                            .setSmallIcon(R.drawable.ic_notification).setContentTitle(s.name)
                            .setContentText(messages.get(0)).setStyle(style)
                            .setPriority(NotificationCompat.PRIORITY_DEFAULT).setAutoCancel(true).build();
                    NotificationManagerCompat.from(this).notify(s.id.hashCode(), n);
                }
            } catch (Exception e) {
                AlertRules.State previous = load(prefs, s.id);
                AlertRules.Result result = AlertRules.evaluate(previous,
                        new AlertRules.State(null, 0, Double.NaN, 0, false), threshold);
                save(prefs, s.id, result.state);
                if (!result.alerts.isEmpty() && notificationsAllowed()) post(s.name, result.alerts);
            }
        }
    }
    private AlertRules.State read(IloServer s) throws Exception {
        String power;
        int health = 0;
        double temperature = Double.NaN;
        if (s.generation == Generation.LO100) {
            power = Lo100Status.powerOn(s) ? "ON" : "OFF";
            for (SensorReading sensor : Lo100Status.readSensors(s)) {
                if ("Temperature".equalsIgnoreCase(sensor.type()) && sensor.value() != null)
                    temperature = Double.isNaN(temperature) ? sensor.value() : Math.max(temperature, sensor.value());
                if (sensor.status() == SensorReading.Status.CRITICAL || sensor.status() == SensorReading.Status.NON_RECOVERABLE) health = 2;
                else if (sensor.status() == SensorReading.Status.NON_CRITICAL) health = Math.max(health, 1);
            }
        } else {
            try (IloSession session = IloApp.get().openSession(s.id)) {
                power = CoreRibcl.hostPower(session);
                RibclResult raw = session.ribcl("<SERVER_INFO MODE=\"read\"><GET_EMBEDDED_HEALTH/></SERVER_INFO>");
                HealthReport report = HealthReport.parse(raw);
                health = healthLevel(report);
                HealthReport.Temperature hottest = report.hottest();
                if (hottest != null && hottest.current() != null) temperature = hottest.current().doubleValue();
            }
        }
        if ("OFF".equalsIgnoreCase(power)) {
            temperature = Double.NaN; // mesures périmées d'un hôte éteint : pas d'alerte de température
        }
        return new AlertRules.State(power, health, temperature, 0, true);
    }
    private static int healthLevel(HealthReport report) {
        int level = statusLevel(report.overall());
        for (HealthReport.Fan fan : report.fans()) level = Math.max(level, statusLevel(fan.status()));
        for (HealthReport.Temperature temperature : report.temperatures()) level = Math.max(level, statusLevel(temperature.status()));
        level = Math.max(level, componentLevel(report.powerSupplies()));
        level = Math.max(level, componentLevel(report.vrms()));
        level = Math.max(level, componentLevel(report.processors()));
        level = Math.max(level, componentLevel(report.memory()));
        level = Math.max(level, componentLevel(report.nics()));
        level = Math.max(level, componentLevel(report.storage()));
        return level;
    }
    private static int componentLevel(List<HealthReport.Component> components) {
        int level = 0;
        for (HealthReport.Component component : components) level = Math.max(level, statusLevel(component.status()));
        return level;
    }
    private static int statusLevel(HealthReport.Status status) {
        return status == HealthReport.Status.FAILED ? 2 : status == HealthReport.Status.WARNING ? 1 : 0;
    }
    private static AlertRules.State load(android.content.SharedPreferences p, String id) {
        String key = "state_" + id;
        if (!p.contains(key + "_reachable")) return null;
        return new AlertRules.State(p.getString(key + "_power", "INCONNU"), p.getInt(key + "_health", 0),
                Double.longBitsToDouble(p.getLong(key + "_temperature", Double.doubleToLongBits(Double.NaN))),
                p.getInt(key + "_failures", 0), p.getBoolean(key + "_reachable", false));
    }
    private static void save(android.content.SharedPreferences p, String id, AlertRules.State s) {
        String key = "state_" + id;
        p.edit().putString(key + "_power", s.power).putInt(key + "_health", s.health)
                .putLong(key + "_temperature", Double.doubleToLongBits(s.temperature))
                .putInt(key + "_failures", s.failures).putBoolean(key + "_reachable", s.reachable).apply();
    }
    private boolean notificationsAllowed() {
        return Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }
    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager m = getSystemService(NotificationManager.class);
            if (m.getNotificationChannel(CHANNEL) == null)
                m.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.monitor_channel), NotificationManager.IMPORTANCE_DEFAULT));
        }
    }
    private List<String> render(List<AlertRules.Alert> alerts) {
        List<String> messages = new java.util.ArrayList<>(alerts.size());
        for (AlertRules.Alert alert : alerts) {
            switch (alert.type) {
                case POWER_CHANGED:
                    messages.add(getString(R.string.monitor_alert_power, powerLabel(alert.previousPower), powerLabel(alert.currentPower))); break;
                case HEALTH_CRITICAL: messages.add(getString(R.string.monitor_alert_critical)); break;
                case HEALTH_DEGRADED: messages.add(getString(R.string.monitor_alert_degraded)); break;
                case HEALTH_RECOVERED: messages.add(getString(R.string.monitor_alert_health_recovered)); break;
                case TEMPERATURE_HIGH: messages.add(getString(R.string.monitor_alert_temperature, alert.temperature)); break;
                case TEMPERATURE_RECOVERED: messages.add(getString(R.string.monitor_alert_temperature_recovered)); break;
                case UNREACHABLE: messages.add(getString(R.string.monitor_alert_unreachable)); break;
                case RECONNECTED: messages.add(getString(R.string.monitor_alert_reconnected)); break;
            }
        }
        return messages;
    }
    private String powerLabel(String power) {
        return "ON".equals(power) ? getString(R.string.monitor_power_on)
                : "OFF".equals(power) ? getString(R.string.monitor_power_off) : getString(R.string.monitor_unknown);
    }
    private void post(String name, List<AlertRules.Alert> alerts) {
        List<String> messages = render(alerts);
        NotificationCompat.InboxStyle style = new NotificationCompat.InboxStyle().setBigContentTitle(name);
        for (String line : messages) style.addLine(line);
        Notification n = new NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(name).setContentText(messages.get(0)).setStyle(style).setAutoCancel(true).build();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return; // permission refusée : aucune notification
        }
        try {
            NotificationManagerCompat.from(this).notify(name.hashCode(), n);
        } catch (SecurityException refused) {
            // permission retirée entre-temps
        }
    }
}
