package eu.lerenard.ilo;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import eu.lerenard.ilo.core.Generation;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.ribcl.RibclResult;
import java.io.IOException;
import java.util.concurrent.RejectedExecutionException;
import org.w3c.dom.Element;

/**
 * Base des écrans de rubrique : récupère le serveur, exécute le travail réseau hors du thread UI (une
 * session ouverte puis fermée dans un {@code finally} à chaque opération), affiche les erreurs et traduit
 * les refus RIBCL {@code 0x0001} / {@code 0x003C} en « non pris en charge par cette iLO ».
 */
public abstract class SecBaseActivity extends Activity {
    static final String EXTRA_SERVER_ID = "server_id";

    /** Statut RIBCL non nul ; {@code unsupported} pour 0x0001 et 0x003C. */
    static final class RibclError extends IOException {
        private static final long serialVersionUID = 1L;
        final String code;
        final boolean unsupported;

        RibclError(String code, String message, boolean unsupported) {
            super(message);
            this.code = code;
            this.unsupported = unsupported;
        }
    }

    interface Work<T> {
        T run(IloSession s) throws Exception;
    }

    interface Done<T> {
        void done(T result);
    }

    interface Failed {
        void failed(Throwable t);
    }

    protected String serverId;
    protected IloServer server;
    protected LinearLayout content;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView statusView;
    private ProgressBar progress;
    private int busy;
    private boolean destroyed;
    private boolean started;
    private boolean loaded;
    private Object displayedSnapshot;
    private boolean showingRefreshError;
    private Exception reportedRefreshFailure;
    private Runnable detachRead;
    private final Runnable poll = this::load;

    /** Titre de l'écran. */
    protected abstract int titleRes();

    /** Charge (ou recharge) les données ; appelé au premier affichage et à chaque actualisation. */
    protected abstract void load();

    /** Réservé aux tableaux de bord visibles ; {@link #load()} lance une lecture via runReadThen. */
    protected boolean autoRefresh() {
        return false;
    }

    /** Faux pour les écrans qui placent leur propre liste défilante dans {@link #content}. */
    protected boolean scrollable() {
        return true;
    }

    /** Vrai si l'écran affiche l'action « Actualiser ». */
    protected boolean refreshable() {
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        serverId = getIntent().getStringExtra(EXTRA_SERVER_ID);
        server = IloApp.get().server(serverId);
        if (server == null) {
            Toast.makeText(this, R.string.sec_err_unknown_server, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        setTitle(getString(titleRes()) + " · " + server.name);
        setContentView(R.layout.sec_base);
        statusView = findViewById(R.id.sec_status);
        progress = findViewById(R.id.sec_progress);
        android.widget.FrameLayout host = findViewById(R.id.sec_host);
        if (scrollable()) {
            LayoutInflater.from(this).inflate(R.layout.sec_scroll, host, true);
            content = host.findViewById(R.id.sec_content);
        } else {
            content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            host.addView(content, new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        }
        onReady();
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        if (server != null && !isGone() && (!loaded || autoRefresh())) {
            loaded = true;
            load();
        }
    }

    @Override
    protected void onStop() {
        started = false;
        ui.removeCallbacks(poll);
        if (detachRead != null) {
            detachRead.run();
            detachRead = null;
            setBusy(false);
        }
        super.onStop();
    }

    /** Appelé après la création des vues et avant le premier {@link #load()}. */
    protected void onReady() {
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (refreshable()) {
            MenuItem m = menu.add(Menu.NONE, 1, Menu.NONE, R.string.sec_refresh);
            m.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        }
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == 1) {
            load();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }

    protected boolean isGone() {
        return destroyed || isFinishing();
    }

    protected boolean isIlo2() {
        return server != null && server.generation == Generation.ILO2;
    }

    protected boolean isIlo3() {
        return server != null && server.generation == Generation.ILO3;
    }

    // ---------------------------------------------------------------------------------------------
    // Travail réseau

    /**
     * Lit l'instantané complet de cette rubrique, sans effets de bord. Au retour sur l'écran,
     * rend d'abord la dernière lecture réussie ; le résultat frais arrive de l'exécuteur du serveur.
     * Les filtres, formulaires indépendants et écritures restent sur {@link #run(Work, Done)}.
     */
    protected final <T> void runReadThen(Work<T> work, Done<T> done) {
        if (!started || isGone() || detachRead != null) {
            return;
        }
        IloApp.ReadSnapshot<T> snapshot = IloApp.get().readSnapshot(server, getClass());
        if (snapshot == null) {
            // Ne pas mélanger le contenu de l'ancien profil et les lectures du nouveau.
            finish();
            return;
        }
        if (snapshot.value != null && displayedSnapshot != snapshot.value) {
            renderSnapshot(snapshot.value, done);
        }
        if (snapshot.failure != null && snapshot.failure != reportedRefreshFailure) {
            showRefreshError(snapshot.failure, snapshot.value != null);
        }
        ui.removeCallbacks(poll);
        setBusy(true);
        detachRead = snapshot.refresh(work, (data, error, current) -> {
            detachRead = null;
            setBusy(false);
            if (!started || isGone()) {
                return;
            }
            if (!current) {
                finish();
                return;
            }
            if (error == null) {
                renderSnapshot(data, done);
            } else {
                showRefreshError(error, snapshot.value != null);
            }
            if (autoRefresh()) {
                ui.postDelayed(poll, isIlo2() ? 20_000L : 5_000L);
            }
        });
    }

    private <T> void renderSnapshot(T value, Done<T> done) {
        reportedRefreshFailure = null;
        if (showingRefreshError) {
            clearStatus();
        }
        displayedSnapshot = value;
        done.done(value);
    }

    private void showRefreshError(Exception error, boolean hasSnapshot) {
        if (hasSnapshot) {
            showStatus(getString(R.string.sec_refresh_stale, describe(error)), SecViews.BAD);
        } else {
            showError(error);
        }
        showingRefreshError = true;
        reportedRefreshFailure = error;
    }

    protected <T> void run(Work<T> work, Done<T> done) {
        run(work, done, null);
    }

    /**
     * Exécute {@code work} sur l'exécuteur du serveur avec une session ouverte puis fermée dans un
     * {@code finally}, puis rend le résultat sur le thread UI. En cas d'échec, {@code failed} est appelé s'il
     * est fourni, sinon l'erreur est affichée dans la barre d'état.
     */
    protected <T> void run(Work<T> work, Done<T> done, Failed failed) {
        setBusy(true);
        clearStatus();
        Runnable job = () -> {
            T result = null;
            Throwable error = null;
            try (IloSession s = IloApp.get().openSession(serverId)) {
                result = work.run(s);
            } catch (Throwable t) {
                error = t;
            }
            final T r = result;
            final Throwable e = error;
            ui.post(() -> {
                setBusy(false);
                if (isGone()) {
                    return;
                }
                if (e != null) {
                    if (failed != null) {
                        failed.failed(e);
                    } else {
                        showError(e);
                    }
                } else if (done != null) {
                    done.done(r);
                }
            });
        };
        try {
            IloApp.get().executorFor(serverId).execute(job);
        } catch (RejectedExecutionException e) {
            setBusy(false);
            showError(e);
        }
    }

    private void setBusy(boolean b) {
        busy += b ? 1 : -1;
        if (busy < 0) {
            busy = 0;
        }
        if (progress != null) {
            progress.setVisibility(busy > 0 ? View.VISIBLE : View.INVISIBLE);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // RIBCL

    /** Envoie un bloc et lève {@link RibclError} si l'iLO répond par un statut non nul. */
    static RibclResult ribcl(IloSession s, String block) throws IOException {
        RibclResult r = s.ribcl(block);
        RibclResult.Status err = r.error();
        if (err != null) {
            throw error(err);
        }
        return r;
    }

    /** Comme {@link #ribcl} mais renvoie null si la commande n'est pas prise en charge par cette iLO. */
    static RibclResult optional(IloSession s, String block) throws IOException {
        try {
            return ribcl(s, block);
        } catch (RibclError e) {
            if (e.unsupported) {
                return null;
            }
            throw e;
        }
    }

    static RibclError error(RibclResult.Status st) {
        String code = st.code == null ? "" : st.code.trim();
        boolean unsupported = code.equalsIgnoreCase("0x0001") || code.equalsIgnoreCase("0x003C");
        String msg = unsupported ? null : st.message;
        return new RibclError(code, msg, unsupported);
    }

    static String read(String block, String command) {
        return "<" + block + " MODE=\"read\"><" + command + "/></" + block + ">";
    }

    static String write(String block, String body) {
        return "<" + block + " MODE=\"write\">" + body + "</" + block + ">";
    }

    /** Premier élément portant un de ces noms dans la réponse, ou null. */
    static Element find(RibclResult r, String... tags) {
        return r == null ? null : SecDom.first(r.data(), tags);
    }

    // ---------------------------------------------------------------------------------------------
    // Affichage

    protected String describe(Throwable t) {
        if (t instanceof RibclError) {
            RibclError e = (RibclError) t;
            if (e.unsupported) {
                return getString(R.string.sec_err_unsupported);
            }
            return getString(R.string.sec_err_ribcl, e.code, e.getMessage());
        }
        return IloApp.get().describeError(t);
    }

    protected void showError(Throwable t) {
        showStatus(describe(t), SecViews.BAD);
    }

    protected void showInfo(CharSequence s) {
        showStatus(s, SecViews.OK);
    }

    protected void showStatus(CharSequence s, int color) {
        showingRefreshError = false;
        if (statusView == null) {
            return;
        }
        statusView.setText(s);
        statusView.setTextColor(SecViews.color(this, color));
        statusView.setVisibility(View.VISIBLE);
    }

    protected void clearStatus() {
        showingRefreshError = false;
        if (statusView != null) {
            statusView.setVisibility(View.GONE);
        }
    }

    /** Ajoute (titre de rubrique optionnel +) une carte au contenu ; renvoie la carte. */
    protected LinearLayout addCard(CharSequence title) {
        if (title != null) {
            content.addView(SecViews.section(this, title));
        }
        LinearLayout c = SecViews.card(this);
        content.addView(c);
        return c;
    }

    /**
     * Affiche dans {@code box} les statuts d'une réponse RIBCL (0x0001 et 0x003C traduits en « non pris en
     * charge par cette iLO ») puis ses données en XML indenté.
     */
    protected void renderResult(LinearLayout box, RibclResult r) {
        box.removeAllViews();
        boolean okShown = false;
        for (RibclResult.Status st : r.statuses()) {
            if (st.isZero()) {
                if (!okShown) { // l'iLO 2 répète un statut nul par bloc : un seul suffit
                    box.addView(SecViews.row(this, st.code, st.message, SecViews.OK));
                    okShown = true;
                }
            } else {
                RibclError e = error(st);
                box.addView(SecViews.row(this, st.code,
                        e.unsupported ? getString(R.string.sec_err_unsupported) : st.message, SecViews.BAD));
            }
        }
        String dump = SecDom.dumpChildren(r.data());
        if (!dump.isEmpty()) {
            TextView t = SecViews.text(this, dump, 12, SecViews.TEXT, false);
            t.setTypeface(android.graphics.Typeface.MONOSPACE);
            t.setTextIsSelectable(true);
            t.setPadding(0, SecViews.dp(this, 8), 0, 0);
            box.addView(t);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Écritures

    /**
     * Demande la confirmation à deux temps puis envoie {@code block}. Les écritures échouées (y compris
     * refus RIBCL) sont affichées ; en cas de succès, {@code onSuccess} est appelé sur le thread UI.
     */
    protected void confirmedWrite(String action, String block, Runnable onSuccess) {
        ConfirmDialog.show(this, server.name, action, () -> writeNow(action, block, onSuccess));
    }

    /** Envoie {@code block} sans confirmation supplémentaire (à n'utiliser que derrière {@link ConfirmDialog}). */
    protected void writeNow(String action, String block, Runnable onSuccess) {
        run(s -> ribcl(s, block), r -> {
            showInfo(getString(R.string.sec_done, action));
            if (onSuccess != null) {
                onSuccess.run();
            }
        });
    }
}
