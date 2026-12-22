package eu.lerenard.ilo;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.widget.Button;

/**
 * Confirmation en deux temps des actions destructives : le nom du serveur et l'action sont
 * affichés, et il faut appuyer deux fois sur « Confirmer » pour exécuter l'action.
 */
public final class ConfirmDialog {
    private ConfirmDialog() {
    }

    public static void show(Activity a, String serverName, String action, Runnable onConfirm) {
        final String first = a.getString(R.string.core_confirm_message, serverName, action);
        final String second = a.getString(R.string.core_confirm_again, serverName, action);
        final AlertDialog dialog = new AlertDialog.Builder(a)
                .setTitle(R.string.core_confirm_title)
                .setMessage(first)
                .setPositiveButton(R.string.core_confirm, null)
                .setNegativeButton(R.string.core_cancel, null)
                .create();
        dialog.setOnShowListener(d -> {
            Button ok = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
            final boolean[] armed = {false};
            ok.setOnClickListener(v -> {
                if (!armed[0]) {
                    armed[0] = true;
                    dialog.setMessage(second);
                    ok.setTextColor(a.getColor(R.color.core_warning));
                    return;
                }
                dialog.dismiss();
                onConfirm.run();
            });
        });
        dialog.show();
    }
}
