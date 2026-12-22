package eu.lerenard.ilo.desktop;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;

/** Travaux réseau ponctuels hors du thread Swing ; les rappels reviennent sur le thread Swing. */
final class Background {
    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "ilo-bg");
        t.setDaemon(true);
        return t;
    });

    private Background() {
    }

    static <T> void run(Callable<T> work, Consumer<T> ok, Consumer<Throwable> failed) {
        POOL.execute(() -> {
            T result;
            try {
                result = work.call();
            } catch (Throwable t) {
                SwingUtilities.invokeLater(() -> failed.accept(t));
                return;
            }
            SwingUtilities.invokeLater(() -> ok.accept(result));
        });
    }

    static void execute(Runnable r) {
        POOL.execute(r);
    }
}
