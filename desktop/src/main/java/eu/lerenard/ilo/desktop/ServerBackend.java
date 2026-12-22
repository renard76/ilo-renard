package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.IloException;
import eu.lerenard.ilo.core.IloServer;
import eu.lerenard.ilo.core.IloSession;
import eu.lerenard.ilo.core.vmedia.ChannelImageSource;
import eu.lerenard.ilo.core.vmedia.VirtualCd;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Accès réseau d'un serveur, sans Swing. Un seul thread exécute tout (actualisation périodique et actions) : un iLO n'a
 * qu'une réserve minuscule de sessions, il n'y a donc jamais deux échanges simultanés vers lui. Les rappels sont
 * appelés depuis ce thread (l'interface repasse par {@code invokeLater}). L'actualisation s'arrête à
 * {@link #close()}, et les dernières données sont conservées en cas d'erreur.
 */
public final class ServerBackend implements AutoCloseable {
    /** Rappels de l'actualisation périodique (thread de travail). */
    public interface Listener {
        void snapshot(Snapshot snapshot);

        /** Échec du cycle ; {@code last} (peut être {@code null}) reste le dernier état valide. */
        void failed(Throwable error, Snapshot last);
    }

    private final SessionFactory factory;
    private final SnapshotSource source;
    private final ScheduledExecutorService executor;
    private final PowerHistory history = new PowerHistory(720);
    private final Object lock = new Object();
    private IloServer server;
    private volatile Snapshot last;
    private volatile boolean paused;
    private volatile boolean closed;
    private volatile Listener listener;
    private final CompletableFuture<Void> stopped = new CompletableFuture<>();
    private VirtualCd media; // thread de travail uniquement

    ServerBackend(IloServer server, SessionFactory factory) {
        this(server, factory, SnapshotSource.forGeneration(server.generation, factory));
    }

    ServerBackend(IloServer server, SessionFactory factory, SnapshotSource source) {
        this.server = copy(server);
        this.factory = factory;
        this.source = source;
        this.executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ilo-" + server.host);
            t.setDaemon(true);
            return t;
        });
    }

    public ServerBackend(IloServer server) {
        this(server, SessionFactory.DEFAULT);
    }

    private static IloServer copy(IloServer s) {
        IloServer c = new IloServer();
        c.id = s.id;
        c.name = s.name;
        c.host = s.host;
        c.user = s.user;
        c.password = s.password;
        c.pinnedCertSha256 = s.pinnedCertSha256;
        c.generation = s.generation;
        return c;
    }

    /** Génération prise en charge par l'application de bureau ? */
    public boolean supported() {
        return source != null;
    }

    public int refreshSeconds() {
        return source == null ? 0 : source.refreshSeconds();
    }

    /** Copie du serveur avec les identifiants et l'empreinte courants. */
    public IloServer server() {
        synchronized (lock) {
            return copy(server);
        }
    }

    public void updatePassword(String password) {
        synchronized (lock) {
            server.password = password;
        }
    }

    public void updatePin(String sha256) {
        synchronized (lock) {
            server.pinnedCertSha256 = sha256;
        }
    }

    public Snapshot last() {
        return last;
    }

    public List<PowerHistory.Sample> powerHistory() {
        return history.copy();
    }

    /** Suspend l'actualisation périodique (empreinte refusée, identifiants à ressaisir). */
    public void setPaused(boolean paused) {
        this.paused = paused;
    }

    void setListener(Listener l) {
        this.listener = l;
    }

    /** Démarre l'actualisation périodique (première lecture immédiate). */
    public void start(Listener l) {
        if (source == null) {
            throw new IllegalStateException(I18n.f("Génération non prise en charge"));
        }
        setListener(l);
        executor.scheduleWithFixedDelay(this::cycle, 0, source.refreshSeconds(), TimeUnit.SECONDS);
    }

    /** Actualisation immédiate (en plus de la périodique). */
    public void refreshNow() {
        if (!closed && source != null) {
            executor.execute(this::cycle);
        }
    }

    /** Un cycle, sur le thread de travail. Visible pour les tests (appelé directement sans {@link #start}). */
    void cycle() {
        if (paused || closed) {
            return;
        }
        Listener l = listener;
        try {
            Snapshot s = source.read(server(), last);
            last = s;
            if (s.watts != null) {
                history.add(s.timeMillis, s.watts);
            }
            if (l != null && !closed) {
                l.snapshot(s);
            }
        } catch (Throwable t) {
            if (l != null && !closed) {
                l.failed(t, last);
            }
        }
    }

    /** Exécute {@code call} sur le thread de travail avec une session fermée ensuite ; rappels sur ce thread. */
    public <T> void submit(IoCall<T> call, Consumer<T> ok, Consumer<Throwable> failed) {
        submitTask(() -> run(call), ok, failed);
    }

    /** Travail sur le serveur sans session RIBCL (IPMI du LO100). */
    @FunctionalInterface
    public interface ServerCall<T> {
        T apply(IloServer server) throws IOException;
    }

    /** Comme {@link #submit} mais sans session RIBCL : reçoit une copie du serveur. */
    public <T> void submitDirect(ServerCall<T> call, Consumer<T> ok, Consumer<Throwable> failed) {
        submitTask(() -> call.apply(server()), ok, failed);
    }

    @FunctionalInterface
    private interface Task<T> {
        T run() throws IOException;
    }

    private <T> void submitTask(Task<T> task, Consumer<T> ok, Consumer<Throwable> failed) {
        if (closed) {
            return;
        }
        try {
            executor.execute(() -> {
                if (closed) {
                    return;
                }
                T result;
                try {
                    result = task.run();
                } catch (Throwable t) {
                    if (!closed) {
                        failed.accept(t);
                    }
                    return;
                }
                if (!closed) {
                    ok.accept(result);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException closedMeanwhile) {
            // fenêtre fermée entre-temps : rien à faire
        }
    }

    /** Monte le fichier et garde le média actif jusqu'à l'éjection ou l'arrêt du backend. */
    void mountIso(Path file, VirtualCd.Listener listener, Consumer<VirtualCd> ok, Consumer<Throwable> failed) {
        submitTask(() -> {
            if (media != null && media.isOpen()) {
                throw new IloException(I18n.f("Une image ISO locale est déjà montée."));
            }
            closeMedia();
            if (!Files.isRegularFile(file)) {
                throw new IOException("Image ISO introuvable ou fichier non ordinaire.");
            }
            try (IloSession s = factory.open(server())) {
                FileChannel channel = FileChannel.open(file, StandardOpenOption.READ);
                try {
                    media = s.mountVirtualCd(new ChannelImageSource(channel), listener);
                    return media;
                } catch (IOException | RuntimeException e) {
                    try {
                        channel.close();
                    } catch (IOException closeError) {
                        e.addSuppressed(closeError);
                    }
                    throw e;
                }
            }
        }, ok, failed);
    }

    void ejectIso(Runnable ok, Consumer<Throwable> failed) {
        submitTask(() -> {
            closeMedia();
            return null;
        }, unused -> ok.run(), failed);
    }

    private void closeMedia() {
        if (media != null) {
            media.close();
            media = null;
        }
    }

    /** Ouvre une session, exécute et ferme (thread appelant). */
    <T> T run(IoCall<T> call) throws IOException {
        IloServer current = server();
        if (!current.generation.isIlo()) {
            throw new IloException(I18n.f("Cette action n'existe pas pour ce type de contrôleur"));
        }
        IloSession s = factory.open(current);
        try {
            return call.apply(s);
        } finally {
            s.close();
        }
    }

    @Override
    public void close() {
        closeAsync();
    }

    synchronized CompletableFuture<Void> closeAsync() {
        if (!closed) {
            closed = true;
            executor.execute(() -> {
                try {
                    closeMedia();
                    stopped.complete(null);
                } catch (RuntimeException e) {
                    stopped.completeExceptionally(e);
                }
            });
            executor.shutdown(); // laisse finir un montage en cours avant de le démonter
        }
        return stopped;
    }
}
