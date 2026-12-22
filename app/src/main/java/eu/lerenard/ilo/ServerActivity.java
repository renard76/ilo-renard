package eu.lerenard.ilo;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;

/** Écran principal d'un serveur : les rubriques sont regroupées par usage. */
public class ServerActivity extends Activity {
    private record MenuRow(int title, int subtitle, Class<? extends Activity> destination) {
        MenuRow(int heading) {
            this(heading, 0, null);
        }

        boolean isHeading() {
            return destination == null;
        }
    }

    private static final MenuRow[] MENU = {
        new MenuRow(R.string.core_nav_remote),
        new MenuRow(R.string.core_sec_console, R.string.core_sec_console_sub, ConsoleActivity.class),
        new MenuRow(R.string.core_sec_media, R.string.core_sec_media_sub, VirtualMediaActivity.class),
        new MenuRow(R.string.core_nav_monitoring),
        new MenuRow(R.string.core_sec_overview, R.string.core_sec_overview_sub, OverviewActivity.class),
        new MenuRow(R.string.core_sec_health, R.string.core_sec_health_sub, HealthActivity.class),
        new MenuRow(R.string.core_sec_logs, R.string.core_sec_logs_sub, LogsActivity.class),
        new MenuRow(R.string.core_nav_control),
        new MenuRow(R.string.core_sec_power, R.string.core_sec_power_sub, PowerActivity.class),
        new MenuRow(R.string.core_sec_boot, R.string.core_sec_boot_sub, BootActivity.class),
        new MenuRow(R.string.core_nav_management),
        new MenuRow(R.string.core_sec_network, R.string.core_sec_network_sub, NetworkActivity.class),
        new MenuRow(R.string.core_sec_explorer, R.string.core_sec_explorer_sub, ExplorerActivity.class),
    };

    private String serverId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        serverId = getIntent().getStringExtra("server_id");
        IloServer server = IloApp.get().server(serverId);
        if (server == null || server.generation == null) {
            Toast.makeText(this, R.string.core_err_unknown_server, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (server.generation == Generation.LO100) {
            // Le LO100 n'a pas de rubriques iLO : son écran unique remplace celui-ci.
            startActivity(new Intent(this, Lo100Activity.class).putExtra("server_id", serverId));
            finish();
            return;
        }
        setContentView(R.layout.core_server);
        setTitle(server.name);
        android.app.ActionBar bar = getActionBar();
        if (bar != null) {
            bar.setDisplayHomeAsUpEnabled(true);
        }
        ((TextView) findViewById(R.id.core_server_title)).setText(server.name);
        ((TextView) findViewById(R.id.core_server_subtitle)).setText(
                getString(R.string.core_row_detail, server.host, CoreUi.generationLabel(this, server.generation)));
        ListView list = findViewById(R.id.core_section_list);
        list.setAdapter(new BaseAdapter() {
            @Override
            public boolean areAllItemsEnabled() {
                return false;
            }

            @Override
            public boolean isEnabled(int position) {
                return !MENU[position].isHeading();
            }

            @Override
            public int getViewTypeCount() {
                return 2;
            }

            @Override
            public int getItemViewType(int position) {
                return MENU[position].isHeading() ? 0 : 1;
            }

            @Override
            public int getCount() {
                return MENU.length;
            }

            @Override
            public MenuRow getItem(int position) {
                return MENU[position];
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                MenuRow row = getItem(position);
                if (row.isHeading()) {
                    TextView heading = convertView != null ? (TextView) convertView
                            : (TextView) LayoutInflater.from(ServerActivity.this)
                                    .inflate(R.layout.core_section_heading, parent, false);
                    heading.setText(row.title());
                    return heading;
                }
                View v = convertView != null ? convertView
                        : LayoutInflater.from(ServerActivity.this).inflate(R.layout.core_section_row, parent, false);
                ((TextView) v.findViewById(R.id.core_section_title)).setText(row.title());
                ((TextView) v.findViewById(R.id.core_section_subtitle)).setText(row.subtitle());
                return v;
            }
        });
        list.setOnItemClickListener((p, v, pos, id) -> open(MENU[pos]));
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void open(MenuRow row) {
        Intent i = new Intent(this, row.destination()).putExtra("server_id", serverId);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.core_sec_unavailable, Toast.LENGTH_LONG).show();
        }
    }
}
