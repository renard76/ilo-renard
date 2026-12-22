package eu.lerenard.ilo.core.kvm.pointer;

import java.util.ArrayList;
import java.util.List;

/**
 * Transforme un déplacement voulu à l'écran distant (en pixels) en événements souris bruts qui, une fois accélérés
 * par l'hôte, le reproduisent. L'écart d'arrondi est reporté sur le mouvement suivant : le pointeur distant ne
 * dérive pas par rapport au pointeur local. Non thread-safe : un compensateur par session.
 */
public final class MouseCompensator {
    /** Événements bruts maximum pour un seul déplacement (au-delà, le reste est reporté). */
    private static final int MAX_EVENTS = 12;
    private static final int MAX_RAW = 127;
    /** Reste (en pixels distants) au-delà duquel on ne reporte rien. */
    private static final double MAX_CARRY = 6;

    private volatile MouseCalibration calibration = MouseCalibration.identity();
    private double carryX;
    private double carryY;

    public void setCalibration(MouseCalibration value) {
        calibration = value == null ? MouseCalibration.identity() : value;
        reset();
    }

    public MouseCalibration calibration() {
        return calibration;
    }

    /** Oublie le reste reporté (après un alignement, par exemple). */
    public void reset() {
        carryX = 0;
        carryY = 0;
    }

    /** Événements bruts {@code {dx, dy}} à envoyer pour déplacer le pointeur distant de {@code (hostDx, hostDy)} pixels. */
    public List<int[]> plan(double hostDx, double hostDy) {
        List<int[]> events = new ArrayList<>(2);
        MouseCalibration cal = calibration;
        if (cal.isIdentity()) {
            double tx = hostDx + carryX, ty = hostDy + carryY;
            int ix = (int) Math.round(tx), iy = (int) Math.round(ty);
            carryX = tx - ix;
            carryY = ty - iy;
            if (ix != 0 || iy != 0) {
                events.add(new int[] {ix, iy});
            }
            return events;
        }
        double wantX = hostDx + carryX, wantY = hostDy + carryY;
        for (int n = 0; n < MAX_EVENTS; n++) {
            double magnitude = Math.hypot(wantX, wantY);
            if (magnitude < 0.5) {
                break;
            }
            double raw = bestRaw(cal, magnitude);
            double host = cal.host(raw);
            if (host <= 0) {
                break;
            }
            double k = raw / magnitude;
            int rx = clamp((int) Math.round(wantX * k)), ry = clamp((int) Math.round(wantY * k));
            if (rx == 0 && ry == 0) {
                // trop petit pour un événement : on laisse s'accumuler
                break;
            }
            double rawMagnitude = Math.hypot(rx, ry);
            double scale = cal.host(rawMagnitude) / rawMagnitude;
            events.add(new int[] {rx, ry});
            wantX -= rx * scale;
            wantY -= ry * scale;
        }
        // Ne reporter qu'un petit reste d'arrondi : un grand écart (déplacement qui dépasse MAX_EVENTS, retour au coin)
        // ne doit pas être rejoué par le mouvement suivant.
        if (Math.hypot(wantX, wantY) > MAX_CARRY) {
            wantX = 0;
            wantY = 0;
        }
        carryX = wantX;
        carryY = wantY;
        return events;
    }

    /** Taille d'événement dont le déplacement hôte approche le mieux {@code target} (plus petit si égalité, borné). */
    private static double bestRaw(MouseCalibration cal, double target) {
        double best = 1;
        double bestError = Double.MAX_VALUE;
        for (int raw = 1; raw <= MAX_RAW; raw++) {
            double error = Math.abs(cal.host(raw) - target);
            if (error < bestError - 1e-9) {
                bestError = error;
                best = raw;
            }
        }
        return best;
    }

    private static int clamp(int v) {
        return Math.max(-MAX_RAW, Math.min(MAX_RAW, v));
    }
}
