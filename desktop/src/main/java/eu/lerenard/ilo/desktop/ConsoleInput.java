package eu.lerenard.ilo.desktop;

import eu.lerenard.ilo.core.kvm.ConsoleSession;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/**
 * Envoie clavier et souris à la console sur un thread dédié (jamais le thread Swing), dans l'ordre. Les déplacements
 * de souris sont regroupés pendant que l'envoi précédent est en cours. Implémente {@link ConsoleSession} pour que
 * {@link KeyTranslator} n'ait pas à connaître le thread d'envoi.
 */
final class ConsoleInput implements ConsoleSession {
    private final ExecutorService pump = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ilo-console-input");
        t.setDaemon(true);
        return t;
    });
    private final Object moveLock = new Object();
    private volatile ConsoleSession target;
    private int pendingDx;
    private int pendingDy;
    private boolean flushQueued;

    /** Console cible (ou {@code null} entre deux connexions). */
    void setTarget(ConsoleSession c) {
        target = c;
    }

    private void post(Consumer<ConsoleSession> action) {
        try {
            pump.execute(() -> {
                ConsoleSession c = target;
                if (c != null && c.isOpen()) {
                    try {
                        action.accept(c);
                    } catch (RuntimeException e) {
                        // la console peut se fermer pendant l'envoi : l'état est signalé par onClosed
                    }
                }
            });
        } catch (RejectedExecutionException closed) {
            // arrêt en cours : les touches sont déjà relâchées
        }
    }

    /** Termine après avoir envoyé ce qui est déjà en file. */
    void shutdown() {
        pump.shutdown();
    }

    @Override
    public void keyDown(int hidUsage) {
        post(c -> c.keyDown(hidUsage));
    }

    @Override
    public void keyUp(int hidUsage) {
        post(c -> c.keyUp(hidUsage));
    }

    @Override
    public void releaseAllKeys() {
        post(ConsoleSession::releaseAllKeys);
    }

    @Override
    public void typeText(String text) {
        post(c -> c.typeText(text));
    }

    @Override
    public void mouseMove(int dx, int dy) {
        synchronized (moveLock) {
            pendingDx += dx;
            pendingDy += dy;
            if (flushQueued) {
                return;
            }
            flushQueued = true;
        }
        post(c -> {
            int x;
            int y;
            synchronized (moveLock) {
                x = pendingDx;
                y = pendingDy;
                pendingDx = 0;
                pendingDy = 0;
                flushQueued = false;
            }
            if (x != 0 || y != 0) {
                c.mouseMove(x, y);
            }
        });
    }

    private int absoluteX;
    private int absoluteY;
    private boolean absoluteQueued;

    @Override
    public boolean supportsAbsoluteMouse() {
        ConsoleSession c = target;
        return c != null && c.supportsAbsoluteMouse();
    }

    @Override
    public void setAbsoluteMouse(boolean absolute) {
        post(c -> c.setAbsoluteMouse(absolute));
    }

    /** Position absolue : seule la dernière position en attente est envoyée. */
    @Override
    public void mouseMoveTo(int x, int y) {
        synchronized (moveLock) {
            absoluteX = x;
            absoluteY = y;
            if (absoluteQueued) {
                return;
            }
            absoluteQueued = true;
        }
        post(c -> {
            int px;
            int py;
            synchronized (moveLock) {
                px = absoluteX;
                py = absoluteY;
                absoluteQueued = false;
            }
            c.mouseMoveTo(px, py);
        });
    }

    /**
     * Série de déplacements envoyés tels quels, espacés de 8 ms comme lors du calibrage : l'accélération de l'hôte
     * dépend de la vitesse, donc d'événements rapprochés donneraient un déplacement plus grand que mesuré.
     */
    void mouseMoveBurst(java.util.List<int[]> events) {
        if (events.isEmpty()) {
            return;
        }
        post(c -> {
            for (int i = 0; i < events.size(); i++) {
                c.mouseMove(events.get(i)[0], events.get(i)[1]);
                if (i + 1 < events.size()) {
                    try {
                        Thread.sleep(8);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        });
    }

    /** Déplacement envoyé tel quel, sans regroupement : la taille de chaque événement compte pour l'accélération de l'hôte. */
    void mouseMoveExact(int dx, int dy) {
        post(c -> c.mouseMove(dx, dy));
    }

    @Override
    public void mouseButton(int button, boolean down) {
        post(c -> c.mouseButton(button, down));
    }

    @Override
    public void ctrlAltDel() {
        post(ConsoleSession::ctrlAltDel);
    }

    @Override
    public void refresh() {
        post(ConsoleSession::refresh);
    }

    @Override
    public boolean isOpen() {
        ConsoleSession c = target;
        return c != null && c.isOpen();
    }

    @Override
    public void close() {
        // la fermeture de la console réelle appartient à la fenêtre
    }
}
