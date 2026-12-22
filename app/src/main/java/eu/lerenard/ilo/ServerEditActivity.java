package eu.lerenard.ilo;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;
import eu.lerenard.ilo.core.Detect;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSessions;
import java.util.Locale;

/**
 * Création et modification d'un profil. Épinglage du certificat à la première connexion (TOFU) :
 * l'empreinte est affichée et doit être acceptée ; si elle change, l'enregistrement est refusé tant
 * que l'utilisateur n'a pas choisi « Faire confiance à la nouvelle empreinte ».
 */
public class ServerEditActivity extends Activity {
    private EditText name;
    private EditText host;
    private EditText user;
    private EditText password;
    private Button detect;
    private Button trust;
    private TextView info;
    private TextView fingerprint;

    private IloServer original;
    /** Hôte pour lequel {@link #generation} et {@link #pinned} sont valables. */
    private String validHost;
    private Generation generation;
    private String model;
    private String firmware;
    private String pinned;
    /** Empreinte observée différente de l'empreinte épinglée, en attente d'une décision. */
    private String changedFingerprint;
    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.core_server_edit);
        name = findViewById(R.id.core_edit_name);
        host = findViewById(R.id.core_edit_host);
        user = findViewById(R.id.core_edit_user);
        password = findViewById(R.id.core_edit_password);
        detect = findViewById(R.id.core_edit_detect);
        trust = findViewById(R.id.core_edit_trust);
        info = findViewById(R.id.core_edit_info);
        fingerprint = findViewById(R.id.core_edit_fingerprint);

        original = IloApp.get().server(getIntent().getStringExtra("server_id"));
        if (original != null) {
            setTitle(R.string.core_edit_title);
            name.setText(original.name);
            host.setText(original.host);
            user.setText(original.user);
            password.setText(original.password);
            validHost = original.host;
            generation = original.generation;
            pinned = original.pinnedCertSha256;
        } else {
            setTitle(R.string.core_add_server);
        }
        host.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (validHost != null && !s.toString().trim().equals(validHost)) {
                    validHost = null;
                    generation = null;
                    model = null;
                    firmware = null;
                    pinned = null;
                    changedFingerprint = null;
                    render();
                }
            }
        });
        detect.setOnClickListener(v -> detect());
        trust.setOnClickListener(v -> {
            pinned = changedFingerprint;
            changedFingerprint = null;
            render();
        });
        findViewById(R.id.core_edit_save).setOnClickListener(v -> save());
        render();
    }

    private void render() {
        if (generation == null) {
            info.setText(R.string.core_edit_not_detected);
        } else {
            StringBuilder sb = new StringBuilder(CoreUi.generationLabel(this, generation));
            if (model != null && !model.isEmpty()) {
                sb.append(" · ").append(model);
            }
            if (firmware != null && !firmware.isEmpty()) {
                sb.append(" · ").append(getString(R.string.core_edit_firmware, firmware));
            }
            info.setText(sb);
        }
        if (generation == Generation.LO100) {
            trust.setVisibility(View.GONE);
            fingerprint.setTextColor(getColor(R.color.core_text_secondary));
            fingerprint.setText(R.string.lo100_edit_no_pin);
        } else if (changedFingerprint != null) {
            fingerprint.setText(getString(R.string.core_edit_fp_changed, pinned, changedFingerprint));
            fingerprint.setTextColor(getColor(R.color.core_warning));
            trust.setVisibility(View.VISIBLE);
        } else {
            trust.setVisibility(View.GONE);
            fingerprint.setTextColor(getColor(R.color.core_text_secondary));
            fingerprint.setText(pinned == null ? getString(R.string.core_edit_fp_none)
                    : getString(R.string.core_edit_fp_pinned, pinned));
        }
        detect.setEnabled(!busy);
    }

    private void detect() {
        final String h = host.getText().toString().trim();
        if (h.isEmpty()) {
            host.setError(getString(R.string.core_edit_required));
            return;
        }
        busy = true;
        detect.setText(R.string.core_edit_detecting);
        render();
        IloApp.get().executor().execute(() -> {
            Detect.Result r = null;
            String observed = null;
            String error = null;
            try {
                r = Detect.probe(h);
                if (r.generation.isIlo()) {
                    observed = IloSessions.fetchCertificateSha256(h, r.generation).toLowerCase(Locale.ROOT);
                }
            } catch (Exception e) {
                error = IloApp.get().describeError(e);
            }
            final Detect.Result fr = r;
            final String fo = observed;
            final String fe = error;
            runOnUiThread(() -> {
                if (isDestroyed()) {
                    return;
                }
                busy = false;
                detect.setText(R.string.core_edit_detect);
                if (fr != null) {
                    // La détection porte sur cet hôte : elle remplace l'état précédent.
                    String previousPin = h.equals(validHost) && fr.generation.isIlo() ? pinned : null;
                    validHost = h;
                    generation = fr.generation;
                    model = fr.model;
                    firmware = fr.firmware;
                    pinned = previousPin;
                    changedFingerprint = null;
                }
                if (fe != null) {
                    render();
                    new AlertDialog.Builder(this).setTitle(R.string.core_edit_detect_failed)
                            .setMessage(fe).setPositiveButton(android.R.string.ok, null).show();
                    return;
                }
                if (generation == Generation.LO100) {
                    // IPMI chiffré, sans certificat : rien à épingler.
                    pinned = null;
                    changedFingerprint = null;
                    render();
                    return;
                }
                handleFingerprint(fo);
            });
        });
    }

    private void handleFingerprint(final String observed) {
        if (pinned == null) {
            render();
            new AlertDialog.Builder(this)
                    .setTitle(R.string.core_edit_first_title)
                    .setMessage(getString(R.string.core_edit_first_message, observed))
                    .setCancelable(false)
                    .setPositiveButton(R.string.core_edit_trust_action, (d, w) -> {
                        pinned = observed;
                        render();
                    })
                    .setNegativeButton(R.string.core_cancel, null)
                    .show();
        } else if (!pinned.equalsIgnoreCase(observed)) {
            changedFingerprint = observed;
            render();
        } else {
            render();
        }
    }

    private void save() {
        String n = name.getText().toString().trim();
        String h = host.getText().toString().trim();
        String u = user.getText().toString().trim();
        String p = password.getText().toString();
        if (h.isEmpty()) {
            host.setError(getString(R.string.core_edit_required));
            return;
        }
        if (u.isEmpty()) {
            user.setError(getString(R.string.core_edit_required));
            return;
        }
        if (p.isEmpty()) {
            password.setError(getString(R.string.core_edit_required));
            return;
        }
        if (generation == null || !h.equals(validHost)) {
            toast(R.string.core_edit_need_detect);
            return;
        }
        if (changedFingerprint != null) {
            toast(R.string.core_edit_need_trust);
            return;
        }
        if (pinned == null && generation != Generation.LO100) {
            toast(R.string.core_edit_need_pin);
            return;
        }
        IloServer s = original != null ? original : new IloServer();
        s.name = n.isEmpty() ? h : n;
        s.host = h;
        s.user = u;
        s.password = p;
        s.generation = generation;
        s.pinnedCertSha256 = pinned;
        IloApp.get().store().save(s);
        IloApp.get().invalidateSnapshots(s.id);
        finish();
    }

    private void toast(int res) {
        Toast.makeText(this, res, Toast.LENGTH_LONG).show();
    }
}
