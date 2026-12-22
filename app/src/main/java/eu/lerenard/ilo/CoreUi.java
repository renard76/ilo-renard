package eu.lerenard.ilo;

import android.content.Context;
import android.util.TypedValue;
import eu.lerenard.ilo.core.Generation;

/** Petits utilitaires d'interface partagés par les écrans du noyau. */
final class CoreUi {
    private CoreUi() {
    }

    static String generationLabel(Context c, Generation g) {
        if (g == null) {
            return c.getString(R.string.core_generation_unknown);
        }
        switch (g) {
            case ILO2:
                return "iLO 2";
            case ILO3:
                return "iLO 3";
            default:
                return "LO100";
        }
    }

    static int dp(Context c, int dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp,
                c.getResources().getDisplayMetrics()));
    }
}
