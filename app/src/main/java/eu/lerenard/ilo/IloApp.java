package eu.lerenard.ilo;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.IloSessions;
import eu.lerenard.ilo.core.tls.CertificatePin;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Application : profils, exécuteurs et ouverture de sessions. Aucun appel réseau ne doit être fait
 * sur le thread UI ; tout passe par {@link #executor()} ou {@link #executorFor(String)}.
 */
public final class IloApp extends Application {
    private static volatile IloApp instance;

    private ServerStore store;
    private ExecutorService pool;
    private final Map<String, ExecutorService> perServer = new HashMap<>();

    // Les instantanés et les abonnements ne sont consultés que sur le thread UI.
    private final Map<String, DashboardProfile> dashboards = new HashMap<>();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private static final class DashboardProfile {
        final IloServer server;
        final Map<Class<?>, ReadSnapshot<?>> screens = new HashMap<>();
        volatile boolean valid = true;

        DashboardProfile(IloServer server) {
            this.server = server;
        }
    }

    interface ReadComplete<T> {
        void complete(T value, Exception failure, boolean current);
    }

    final class ReadSnapshot<T> {
        private final DashboardProfile profile;
        private List<ReadComplete<T>> listeners;
        T value;
        Exception failure;

        ReadSnapshot(DashboardProfile profile) {
            this.profile = profile;
        }

        /** Une seule lecture en cours, même pendant le remplacement de l'activité. */
        Runnable refresh(SecBaseActivity.Work<T> work, ReadComplete<T> listener) {
            if (listeners == null) {
                listeners = new ArrayList<>();
                try {
                    executorFor(profile.server.id).execute(() -> fetch(work));
                } catch (RejectedExecutionException e) {
                    ui.post(() -> publish(null, e, true));
                }
            }
            List<ReadComplete<T>> subscribed = listeners;
            subscribed.add(listener);
            return () -> {
                if (listeners == subscribed) {
                    subscribed.remove(listener);
                }
            };
        }

        private void fetch(SecBaseActivity.Work<T> work) {
            if (!isCurrent(profile)) {
                ui.post(() -> publish(null, null, false));
                return;
            }
            try {
                T data;
                try (IloSession session = openProfile(profile.server)) {
                    data = work.run(session);
                }
                ui.post(() -> publish(data, null, true));
            } catch (Exception e) {
                ui.post(() -> publish(null, e, true));
            }
        }

        private void publish(T data, Exception error, boolean attempted) {
            List<ReadComplete<T>> completed = listeners;
            listeners = null;
            boolean current = attempted && isCurrent(profile);
            if (current) {
                if (error == null) {
                    value = data;
                }
                failure = error;
            }
            for (ReadComplete<T> listener : completed) {
                listener.complete(data, error, current);
            }
        }
    }

    @SuppressWarnings("unchecked") // Une rubrique conserve un seul type de données.
    <T> ReadSnapshot<T> readSnapshot(IloServer expected, Class<? extends SecBaseActivity> screen) {
        IloServer latest = server(expected.id);
        DashboardProfile profile = dashboards.get(expected.id);
        if (profile != null && !sameProfile(profile.server, latest)) {
            invalidateSnapshots(expected.id);
            profile = null;
        }
        if (!sameProfile(expected, latest)) {
            return null;
        }
        if (profile == null) {
            profile = new DashboardProfile(latest);
            dashboards.put(expected.id, profile);
        }
        DashboardProfile current = profile;
        return (ReadSnapshot<T>) current.screens.computeIfAbsent(screen, key -> new ReadSnapshot<>(current));
    }

    /** Invalide aussi les lectures déjà en cours après l'enregistrement ou la suppression du profil. */
    void invalidateSnapshots(String serverId) {
        DashboardProfile profile = dashboards.remove(serverId);
        if (profile != null) {
            profile.valid = false;
        }
    }

    private boolean isCurrent(DashboardProfile profile) {
        return profile.valid && sameProfile(profile.server, server(profile.server.id));
    }

    private static boolean sameProfile(IloServer a, IloServer b) {
        return b != null && a.generation == b.generation
                && Objects.equals(a.id, b.id) && Objects.equals(a.name, b.name)
                && Objects.equals(a.host, b.host) && Objects.equals(a.user, b.user)
                && Objects.equals(a.password, b.password)
                && Objects.equals(a.pinnedCertSha256, b.pinnedCertSha256);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        eu.lerenard.ilo.core.i18n.Messages.setLocale(java.util.Locale.getDefault());
        instance = this;
        store = new ServerStore(this);
        pool = newExecutor(8, "ilo-pool");
    }

    public static IloApp get() {
        return instance;
    }

    public ServerStore store() {
        return store;
    }

    /** Copie du profil {@code id}, ou null s'il n'existe pas. */
    public IloServer server(String id) {
        return id == null ? null : store.get(id);
    }

    /** Pool partagé pour les lectures sans ordre imposé. */
    public ExecutorService executor() {
        return pool;
    }

    /** Exécuteur mono-thread d'un serveur : les opérations d'un même iLO y sont sérialisées. */
    public synchronized ExecutorService executorFor(String serverId) {
        ExecutorService e = perServer.get(serverId);
        if (e == null) {
            e = newExecutor(1, "ilo-" + serverId);
            perServer.put(serverId, e);
        }
        return e;
    }

    /** Oublie l'exécuteur d'un profil supprimé. */
    synchronized void forget(String serverId) {
        invalidateSnapshots(serverId);
        ExecutorService e = perServer.remove(serverId);
        if (e != null) {
            e.shutdown();
        }
    }

    /**
     * Ouvre une session vers le serveur {@code id} (bloquant, hors thread UI). Pour iLO 2/3 le
     * certificat doit correspondre à l'empreinte épinglée ; le LO100 n'utilise pas TLS.
     */
    public IloSession openSession(String id) throws IOException {
        return openProfile(server(id));
    }

    private IloSession openProfile(IloServer s) throws IOException {
        if (s == null) {
            throw new IloException(getString(R.string.core_err_unknown_server));
        }
        if (s.generation == null) {
            throw new IloException(getString(R.string.core_err_no_generation));
        }
        if (!s.generation.isIlo()) {
            return IloSessions.open(s, null);
        }
        if (s.pinnedCertSha256 == null || s.pinnedCertSha256.isEmpty()) {
            throw new IloException(getString(R.string.core_err_no_pin));
        }
        return IloSessions.open(s, CertificatePin.strict(s.pinnedCertSha256));
    }

    /** Message lisible pour une exception de transport ou de certificat. */
    public String describeError(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof CertificatePin.CertificateMismatchException) {
                CertificatePin.CertificateMismatchException m =
                        (CertificatePin.CertificateMismatchException) c;
                return getString(R.string.core_err_cert_changed, m.observed);
            }
            if (c.getCause() == c) {
                break;
            }
        }
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }

    private static ExecutorService newExecutor(int threads, String name) {
        ThreadPoolExecutor e = new ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), r -> {
                    Thread t = new Thread(r, name);
                    t.setDaemon(true);
                    return t;
                });
        e.allowCoreThreadTimeOut(true);
        return e;
    }
}
