package eu.lerenard.ilo;

import android.text.InputType;
import android.view.View;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Explorateur RIBCL : l'utilisateur saisit un ou plusieurs blocs ({@code <SERVER_INFO MODE="read">…</SERVER_INFO>}…),
 * l'application les enveloppe dans {@code RIBCL}/{@code LOGIN} avec les identifiants du profil, les envoie et
 * affiche les {@code RESPONSE} et les données. Toute commande en écriture passe par la confirmation à deux
 * temps.
 */
public class ExplorerActivity extends SecBaseActivity {

    private static final String[][] EXAMPLES = {
        {"GET_FW_VERSION", "<RIB_INFO MODE=\"read\">\n  <GET_FW_VERSION/>\n</RIB_INFO>"},
        {"GET_HOST_POWER_STATUS", "<SERVER_INFO MODE=\"read\">\n  <GET_HOST_POWER_STATUS/>\n</SERVER_INFO>"},
        {"GET_EMBEDDED_HEALTH", "<SERVER_INFO MODE=\"read\">\n  <GET_EMBEDDED_HEALTH/>\n</SERVER_INFO>"},
        {"GET_EVENT_LOG (IML)", "<SERVER_INFO MODE=\"read\">\n  <GET_EVENT_LOG/>\n</SERVER_INFO>"},
        {"GET_EVENT_LOG (iLO)", "<RIB_INFO MODE=\"read\">\n  <GET_EVENT_LOG/>\n</RIB_INFO>"},
        {"GET_NETWORK_SETTINGS", "<RIB_INFO MODE=\"read\">\n  <GET_NETWORK_SETTINGS/>\n</RIB_INFO>"},
        {"GET_GLOBAL_SETTINGS", "<RIB_INFO MODE=\"read\">\n  <GET_GLOBAL_SETTINGS/>\n</RIB_INFO>"},
        {"GET_ALL_USER_INFO", "<USER_INFO MODE=\"read\">\n  <GET_ALL_USER_INFO/>\n</USER_INFO>"},
        {"GET_VM_STATUS", "<RIB_INFO MODE=\"read\">\n  <GET_VM_STATUS/>\n</RIB_INFO>"},
        {"GET_DIR_CONFIG", "<DIR_INFO MODE=\"read\">\n  <GET_DIR_CONFIG/>\n</DIR_INFO>"},
    };

    private static final Pattern WRITE_MODE = Pattern.compile("MODE\\s*=\\s*[\"']\\s*write\\s*[\"']",
            Pattern.CASE_INSENSITIVE);
    /** Commandes qui modifient l'état même hors {@code MODE="write"} (garde de sécurité supplémentaire). */
    private static final Pattern MUTATING = Pattern.compile(
            "<\\s*(SET_|MOD_|ADD_|DELETE_|CLEAR_|RESET_|FACTORY_|PRESS_|HOLD_|COLD_|WARM_|INSERT_|EJECT_|UPDATE_"
                    + "|IMPORT_|FIPS_ENABLE|UID_CONTROL|LICENSE|CERTIFICATE_SIGNING|HOTKEY_CONFIG|COMPUTER_LOCK)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ENVELOPE = Pattern.compile(
            "<\\?xml[^>]*\\?>|</?\\s*RIBCL\\b[^>]*>|</?\\s*LOGIN\\b[^>]*>", Pattern.CASE_INSENSITIVE);

    private EditText input;
    private LinearLayout resultBox;

    @Override
    protected int titleRes() {
        return R.string.sec_explorer;
    }

    @Override
    protected boolean refreshable() {
        return false;
    }

    @Override
    protected void load() {
        // Aucune donnée à charger : l'écran est piloté par l'utilisateur.
    }

    @Override
    protected void onReady() {
        content.addView(SecViews.note(this, getString(R.string.sec_explorer_help)));
        List<String> names = new ArrayList<>();
        names.add(getString(R.string.sec_explorer_examples));
        for (String[] e : EXAMPLES) {
            names.add(e[0]);
        }
        Spinner examples = SecViews.spinner(this, names, 0);
        content.addView(examples);
        input = SecViews.edit(this, getString(R.string.sec_explorer_hint), "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setMinLines(8);
        input.setGravity(android.view.Gravity.TOP);
        input.setTypeface(android.graphics.Typeface.MONOSPACE);
        content.addView(input);
        content.addView(SecViews.button(this, getString(R.string.sec_explorer_send), v -> send()));
        resultBox = SecViews.card(this);
        resultBox.setVisibility(View.GONE);
        content.addView(resultBox);

        examples.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position > 0) {
                    input.setText(EXAMPLES[position - 1][1]);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    /** Retire une enveloppe RIBCL/LOGIN saisie par l'utilisateur : les identifiants sont ceux du profil. */
    static String stripEnvelope(String text) {
        return ENVELOPE.matcher(text).replaceAll("").trim();
    }

    static boolean isMutating(String block) {
        return WRITE_MODE.matcher(block).find() || MUTATING.matcher(block).find();
    }

    private void send() {
        String block = stripEnvelope(input.getText().toString());
        if (block.isEmpty()) {
            showStatus(getString(R.string.sec_explorer_empty), SecViews.BAD);
            return;
        }
        clearStatus();
        if (isMutating(block)) {
            ConfirmDialog.show(this, server.name, getString(R.string.sec_explorer_write_action), () -> execute(block));
        } else {
            execute(block);
        }
    }

    private void execute(String block) {
        run(s -> s.ribcl(block), r -> {
            resultBox.setVisibility(View.VISIBLE);
            renderResult(resultBox, r);
        });
    }
}
