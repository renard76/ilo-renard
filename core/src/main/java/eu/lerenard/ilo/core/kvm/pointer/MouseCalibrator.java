package eu.lerenard.ilo.core.kvm.pointer;

import eu.lerenard.ilo.core.i18n.Messages;
import eu.lerenard.ilo.core.kvm.ConsoleSession;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/**
 * Mesure la courbe d'accélération de l'hôte. Le pointeur est ramené dans le coin haut-droit (position connue, car
 * il y est bloqué), puis déplacé vers la gauche par événements de taille fixe ; sa position est relue dans l'image
 * (changement de pixels sur la ligne du haut, que le pointeur touche toujours). Le pointeur de l'hôte doit donc
 * apparaître dans la vidéo.
 */
public final class MouseCalibrator {
    static final int[] STEPS = {1, 2, 4, 6, 8, 12, 16, 24, 32, 48, 64};
    private static final int HOME_EVENTS = 30;
    private static final int TOP_ROWS = 3;
    /** Délai entre événements, proche d'une souris réelle (125 Hz), car l'accélération dépend de la vitesse. */
    private final int eventDelayMs;
    private final int settleMs;

    public MouseCalibrator() {
        this(8, 1100);
    }

    MouseCalibrator(int eventDelayMs, int settleMs) {
        this.eventDelayMs = eventDelayMs;
        this.settleMs = settleMs;
    }

    /** Échec de la mesure (pointeur introuvable, annulation) : le message est destiné à l'utilisateur. */
    public static final class CalibrationException extends Exception {
        private static final long serialVersionUID = 1L;

        public CalibrationException(String message) {
            super(message);
        }
    }

    /**
     * @param progress reçoit un pourcentage 0..100
     * @param cancelled interrogé entre les mesures
     */
    public MouseCalibration calibrate(ConsoleSession session, PixelSource screen, IntConsumer progress,
            BooleanSupplier cancelled) throws CalibrationException, InterruptedException {
        int width = screen.width();
        int height = screen.height();
        if (width < 200 || height < 100) {
            throw new CalibrationException(Messages.t("mouse.calibration.no_image"));
        }
        int travel = Math.min(200, width / 5);
        List<Integer> usedSteps = new ArrayList<>();
        List<Double> measured = new ArrayList<>();
        int[] before = new int[width * height];
        int[] after = new int[width * height];
        int index = 0;
        for (int step : STEPS) {
            if (cancelled != null && cancelled.getAsBoolean()) {
                throw new CalibrationException(Messages.t("mouse.calibration.cancelled"));
            }
            for (int i = 0; i < HOME_EVENTS; i++) {
                session.mouseMove(127, -127);
                Thread.sleep(eventDelayMs + 4);
            }
            Thread.sleep(settleMs);
            if (!screen.copyPixels(before)) {
                throw new CalibrationException(Messages.t("mouse.calibration.resolution_changed"));
            }
            int events = Math.max(2, travel / step);
            for (int i = 0; i < events; i++) {
                session.mouseMove(-step, 0);
                Thread.sleep(eventDelayMs);
            }
            Thread.sleep(settleMs);
            if (!screen.copyPixels(after)) {
                throw new CalibrationException(Messages.t("mouse.calibration.resolution_changed"));
            }
            int tip = leftmostChange(before, after, width);
            if (tip >= 0) {
                double moved = (width - 1) - tip;
                // déplacement saturé contre le bord gauche ou nul : mesure inexploitable
                if (moved > 2 && tip > 3) {
                    usedSteps.add(step);
                    measured.add(moved / events);
                }
            }
            index++;
            if (progress != null) {
                progress.accept(index * 100 / STEPS.length);
            }
        }
        if (usedSteps.size() < 3) {
            throw new CalibrationException(Messages.t("mouse.calibration.pointer_not_found"));
        }
        int[] s = new int[usedSteps.size()];
        double[] h = new double[s.length];
        for (int i = 0; i < s.length; i++) {
            s[i] = usedSteps.get(i);
            h[i] = measured.get(i);
        }
        return new MouseCalibration(s, h);
    }

    /** Abscisse la plus à gauche d'un pixel modifié dans les premières lignes, ou -1. */
    static int leftmostChange(int[] before, int[] after, int width) {
        int best = -1;
        for (int y = 0; y < TOP_ROWS; y++) {
            int row = y * width;
            for (int x = 0; x < width; x++) {
                if (before[row + x] != after[row + x]) {
                    if (best < 0 || x < best) {
                        best = x;
                    }
                    break;
                }
            }
        }
        return best;
    }
}
