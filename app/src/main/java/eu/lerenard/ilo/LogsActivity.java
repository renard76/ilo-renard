package eu.lerenard.ilo;

import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import eu.lerenard.ilo.core.model.LogEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Journaux : IML ({@code SERVER_INFO/GET_EVENT_LOG}) et journal de l'iLO ({@code RIB_INFO/GET_EVENT_LOG}),
 * filtre par gravité et recherche plein texte. Lecture seule : aucun effacement de journal.
 */
public class LogsActivity extends SecBaseActivity {

    private final List<LogEntry> all = new ArrayList<>();
    private final List<LogEntry> shown = new ArrayList<>();
    private Spinner logSpinner;
    private Spinner severitySpinner;
    private TextView countView;
    private LogAdapter adapter;
    private String query = "";
    private boolean skipInitialSelection = true;

    @Override
    protected int titleRes() {
        return R.string.sec_logs;
    }

    @Override
    protected boolean scrollable() {
        return false;
    }

    @Override
    protected void onReady() {
        int pad = SecViews.dp(this, 12);
        content.setPadding(pad, pad / 2, pad, 0);

        logSpinner = SecViews.spinner(this, Arrays.asList(getString(R.string.sec_logs_iml),
                getString(R.string.sec_logs_ilo)), 0);
        content.addView(logSpinner);

        severitySpinner = SecViews.spinner(this, Arrays.asList(getString(R.string.sec_sev_all),
                getString(R.string.sec_sev_failed), getString(R.string.sec_sev_caution),
                getString(R.string.sec_sev_repaired), getString(R.string.sec_sev_info)), 0);
        content.addView(severitySpinner);

        android.widget.EditText search = SecViews.edit(this, getString(R.string.sec_logs_search), "",
                InputType.TYPE_CLASS_TEXT);
        content.addView(search);

        countView = SecViews.text(this, "", 13, SecViews.TEXT2, false);
        countView.setPadding(0, SecViews.dp(this, 4), 0, SecViews.dp(this, 4));
        content.addView(countView);

        ListView list = new ListView(this);
        adapter = new LogAdapter(this);
        list.setAdapter(adapter);
        list.setDivider(new android.graphics.drawable.ColorDrawable(getColor(R.color.core_outline)));
        list.setDividerHeight(SecViews.dp(this, 1));
        content.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        logSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (skipInitialSelection) {
                    skipInitialSelection = false;
                    return;
                }
                load();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        severitySpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                applyFilter();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                applyFilter();
            }
        });
    }

    private boolean isIml() {
        return logSpinner == null || logSpinner.getSelectedItemPosition() == 0;
    }

    @Override
    protected void load() {
        final boolean iml = isIml();
        run(s -> LogEntry.parse(ribcl(s, read(iml ? "SERVER_INFO" : "RIB_INFO", "GET_EVENT_LOG")))
                .newestFirst(), list -> {
            all.clear();
            all.addAll(list);
            applyFilter();
        });
    }

    private void applyFilter() {
        if (adapter == null) {
            return;
        }
        int sel = severitySpinner.getSelectedItemPosition();
        shown.clear();
        for (LogEntry e : all) {
            if (!matchesSeverity(e.severity(), sel)) {
                continue;
            }
            if (!query.isEmpty() && !e.description().toLowerCase(Locale.ROOT).contains(query)
                    && !e.eventClass().toLowerCase(Locale.ROOT).contains(query)
                    && !e.lastUpdateText().toLowerCase(Locale.ROOT).contains(query)) {
                continue;
            }
            shown.add(e);
        }
        countView.setText(getString(R.string.sec_logs_count, shown.size(), all.size()));
        adapter.notifyDataSetChanged();
    }

    /** Index de la liste : 0 toutes, 1 critique, 2 avertissement, 3 réparé, 4 information. */
    private static boolean matchesSeverity(LogEntry.Severity s, int selection) {
        switch (selection) {
            case 1:
                return s == LogEntry.Severity.FAILED || s == LogEntry.Severity.DEGRADED;
            case 2:
                return s == LogEntry.Severity.CAUTION;
            case 3:
                return s == LogEntry.Severity.REPAIRED;
            case 4:
                return s == LogEntry.Severity.INFORMATIONAL || s == LogEntry.Severity.UNKNOWN;
            default:
                return true;
        }
    }

    private final class LogAdapter extends BaseAdapter {
        private final LayoutInflater inflater;

        LogAdapter(Context c) {
            inflater = LayoutInflater.from(c);
        }

        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public Object getItem(int position) {
            return shown.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView != null ? convertView : inflater.inflate(R.layout.sec_log_row, parent, false);
            LogEntry e = shown.get(position);
            TextView head = v.findViewById(R.id.sec_log_head);
            head.setText(e.severityText().isEmpty() ? "—" : e.severityText().toUpperCase(Locale.ROOT));
            head.setTextColor(SecViews.color(LogsActivity.this, SecViews.severityColor(e.severityText())));
            ((TextView) v.findViewById(R.id.sec_log_desc)).setText(e.description());
            StringBuilder meta = new StringBuilder();
            if (!e.eventClass().isEmpty()) {
                meta.append(e.eventClass()).append(" · ");
            }
            meta.append(e.lastUpdateText().trim());
            if (e.count() > 1) {
                meta.append(" · ×").append(e.count());
                if (!e.initialUpdateText().isEmpty() && !e.initialUpdateText().equals(e.lastUpdateText())) {
                    meta.append(" (").append(getString(R.string.sec_logs_since)).append(' ')
                            .append(e.initialUpdateText().trim()).append(')');
                }
            }
            ((TextView) v.findViewById(R.id.sec_log_meta)).setText(meta);
            return v;
        }
    }
}
