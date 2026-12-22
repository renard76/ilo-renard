package eu.lerenard.ilo;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.PorterDuff;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.lo100.Lo100Status;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Liste des serveurs : état d'alimentation lu à l'ouverture, ajout, modification, suppression. */
public class ServerListActivity extends Activity {
    private static final String POWER_CHECKING = "…";
    private static final String POWER_ERROR = "!";

    private final List<IloServer> items = new ArrayList<>();
    /** id → "ON", "OFF", POWER_CHECKING ou POWER_ERROR. */
    private final Map<String, String> power = new HashMap<>();
    private final Map<String, String> errors = new HashMap<>();
    private int epoch;
    private Adapter adapter;
    private TextView empty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.core_server_list);
        setTitle(R.string.app_name);
        ListView list = findViewById(R.id.core_server_list);
        empty = findViewById(R.id.core_server_empty);
        adapter = new Adapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> openServer(items.get(pos)));
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            showActions(items.get(pos));
            return true;
        });
        findViewById(R.id.core_server_add).setOnClickListener(v ->
                startActivity(new Intent(this, ServerEditActivity.class)));
        findViewById(R.id.core_server_fleet).setOnClickListener(v ->
                startActivity(new Intent(this, FleetActivity.class)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onPause() {
        epoch++;
        super.onPause();
    }

    private void refresh() {
        final int myEpoch = ++epoch;
        items.clear();
        items.addAll(IloApp.get().store().all());
        power.clear();
        errors.clear();
        empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        for (IloServer s : items) {
            if (!isComplete(s)) {
                power.put(s.id, POWER_ERROR);
                continue;
            }
            power.put(s.id, POWER_CHECKING);
            final String id = s.id;
            IloApp.get().executorFor(id).execute(() -> {
                String state;
                String error = null;
                IloSession session = null;
                try {
                    if (s.generation == Generation.LO100) {
                        state = Lo100Status.powerOn(IloApp.get().server(id)) ? "ON" : "OFF";
                    } else {
                        session = IloApp.get().openSession(id);
                        String p = CoreRibcl.hostPower(session);
                        state = p == null ? POWER_ERROR : p.toUpperCase(java.util.Locale.ROOT);
                    }
                } catch (Exception e) {
                    state = POWER_ERROR;
                    error = IloApp.get().describeError(e);
                } finally {
                    if (session != null) {
                        session.close();
                    }
                }
                final String fs = state;
                final String fe = error;
                runOnUiThread(() -> {
                    if (epoch != myEpoch || isDestroyed()) {
                        return;
                    }
                    power.put(id, fs);
                    if (fe != null) {
                        errors.put(id, fe);
                    }
                    adapter.notifyDataSetChanged();
                });
            });
        }
        adapter.notifyDataSetChanged();
    }

    /** Un profil iLO a besoin d'une génération et d'une empreinte épinglée ; le LO100 n'a pas de certificat. */
    private static boolean isComplete(IloServer s) {
        return s.generation != null && (s.generation == Generation.LO100 || s.pinnedCertSha256 != null);
    }

    private void openServer(IloServer s) {
        if (!isComplete(s)) {
            Toast.makeText(this, R.string.core_list_incomplete, Toast.LENGTH_LONG).show();
            edit(s);
            return;
        }
        startActivity(new Intent(this, ServerActivity.class).putExtra("server_id", s.id));
    }

    private void edit(IloServer s) {
        startActivity(new Intent(this, ServerEditActivity.class).putExtra("server_id", s.id));
    }

    private void showActions(final IloServer s) {
        String[] labels = {getString(R.string.core_action_edit),
                getString(R.string.core_action_test),
                getString(R.string.core_action_delete)};
        new AlertDialog.Builder(this)
                .setTitle(s.name)
                .setItems(labels, (d, which) -> {
                    if (which == 0) {
                        edit(s);
                    } else if (which == 1) {
                        testConnection(s);
                    } else {
                        ConfirmDialog.show(this, s.name, getString(R.string.core_action_delete_profile), () -> {
                            IloApp.get().store().delete(s.id);
                            IloApp.get().forget(s.id);
                            refresh();
                        });
                    }
                })
                .show();
    }

    private void testConnection(final IloServer s) {
        final AlertDialog progress = new AlertDialog.Builder(this)
                .setTitle(s.name)
                .setMessage(R.string.core_test_running)
                .setCancelable(false)
                .show();
        IloApp.get().executorFor(s.id).execute(() -> {
            String message;
            IloSession session = null;
            try {
                if (s.generation == Generation.LO100) {
                    boolean on = Lo100Status.powerOn(IloApp.get().server(s.id));
                    message = getString(R.string.lo100_test_ok,
                            getString(on ? R.string.core_power_on : R.string.core_power_off));
                } else {
                    session = IloApp.get().openSession(s.id);
                    String p = CoreRibcl.hostPower(session);
                    String[] fw = CoreRibcl.firmware(session);
                    message = getString(R.string.core_test_ok, fw[1] == null ? CoreUi.generationLabel(this, s.generation) : fw[1],
                            fw[0] == null ? "?" : fw[0], p == null ? "?" : p);
                }
            } catch (Exception e) {
                message = getString(R.string.core_test_failed, IloApp.get().describeError(e));
            } finally {
                if (session != null) {
                    session.close();
                }
            }
            final String fm = message;
            runOnUiThread(() -> {
                progress.dismiss();
                if (!isDestroyed()) {
                    new AlertDialog.Builder(this).setTitle(s.name).setMessage(fm)
                            .setPositiveButton(android.R.string.ok, null).show();
                }
            });
        });
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView != null ? convertView
                    : LayoutInflater.from(ServerListActivity.this).inflate(R.layout.core_server_row, parent, false);
            IloServer s = items.get(position);
            ((TextView) v.findViewById(R.id.core_row_name)).setText(s.name);
            String err = errors.get(s.id);
            ((TextView) v.findViewById(R.id.core_row_detail)).setText(err != null ? err
                    : getString(R.string.core_row_detail, s.host, CoreUi.generationLabel(ServerListActivity.this, s.generation)));
            String state = power.get(s.id);
            int color;
            String label;
            if ("ON".equals(state)) {
                color = R.color.core_power_on;
                label = getString(R.string.core_power_on);
            } else if ("OFF".equals(state)) {
                color = R.color.core_power_off;
                label = getString(R.string.core_power_off);
            } else if (POWER_CHECKING.equals(state)) {
                color = R.color.core_power_checking;
                label = POWER_CHECKING;
            } else {
                color = R.color.core_power_error;
                label = getString(R.string.core_power_error);
            }
            int rgb = getColor(color);
            ImageView dot = v.findViewById(R.id.core_row_dot);
            dot.setColorFilter(rgb, PorterDuff.Mode.SRC_IN);
            TextView p = v.findViewById(R.id.core_row_power);
            p.setText(label);
            p.setTextColor(rgb);
            return v;
        }
    }
}
