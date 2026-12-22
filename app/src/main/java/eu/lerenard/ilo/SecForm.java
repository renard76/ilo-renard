package eu.lerenard.ilo;

import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import eu.lerenard.ilo.core.ribcl.RibclClient;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Formulaire construit par code : champs texte, nombre, interrupteur et liste. Mémorise la valeur
 * initiale de chaque champ pour ne renvoyer à l'iLO que ce que l'utilisateur a modifié (les paramètres
 * absents d'une commande d'écriture RIBCL restent inchangés).
 */
final class SecForm {
    enum Type { TEXT, NUMBER, BOOL, ENUM }

    static final class Field {
        final String key;
        final String label;
        final Type type;
        final String initial;
        final List<String> values = new ArrayList<>();
        View input;
        /** Vrai si la liste porte en position 0 une entrée « valeur actuelle » non envoyable. */
        boolean hasCurrentPlaceholder;
        /** Valeur d'écriture correspondant à l'état initial (listes). */
        String baseline = "";

        Field(String key, String label, Type type, String initial) {
            this.key = key;
            this.label = label;
            this.type = type;
            this.initial = initial == null ? "" : initial;
        }
    }

    private final Context ctx;
    private final LinearLayout container;
    private final List<Field> fields = new ArrayList<>();

    SecForm(Context ctx, LinearLayout container) {
        this.ctx = ctx;
        this.container = container;
    }

    List<Field> fields() {
        return fields;
    }

    Field find(String key) {
        for (Field f : fields) {
            if (f.key.equals(key)) {
                return f;
            }
        }
        return null;
    }

    private TextView label(String s) {
        TextView t = SecViews.text(ctx, s, 12, SecViews.TEXT2, false);
        LinearLayout.LayoutParams p = SecViews.matchWrap(ctx, 8);
        t.setLayoutParams(p);
        return t;
    }

    Field text(String key, String label, String initial) {
        return edit(key, label, initial, Type.TEXT, InputType.TYPE_CLASS_TEXT);
    }

    Field number(String key, String label, String initial) {
        return edit(key, label, initial, Type.NUMBER, InputType.TYPE_CLASS_NUMBER);
    }

    private Field edit(String key, String label, String initial, Type type, int inputType) {
        Field f = new Field(key, label, type, initial);
        container.addView(label(label));
        EditText e = SecViews.edit(ctx, label, f.initial, inputType);
        f.input = e;
        container.addView(e);
        fields.add(f);
        return f;
    }

    /** Interrupteur ; {@code initial} accepte Y/N/Yes/No/Enabled/… */
    Field bool(String key, String label, String initial) {
        Field f = new Field(key, label, Type.BOOL, SecDom.yes(initial) ? "Yes" : "No");
        Switch sw = new Switch(ctx);
        sw.setText(label);
        sw.setTextColor(SecViews.color(ctx, SecViews.TEXT));
        sw.setChecked(SecDom.yes(initial));
        sw.setLayoutParams(SecViews.matchWrap(ctx, 8));
        f.input = sw;
        container.addView(sw);
        fields.add(f);
        return f;
    }

    /**
     * Liste de choix. {@code values} sont les valeurs envoyées, {@code labels} leur affichage. Si la valeur
     * actuelle n'est pas dans la liste, elle est ajoutée en tête comme entrée « actuelle » non envoyée.
     */
    Field choice(String key, String label, String current, String[] values, String[] labels) {
        return choice(key, label, current, values, labels, null);
    }

    /**
     * Comme ci-dessus ; {@code aliases[i]} est la forme sous laquelle l'iLO relit la valeur {@code values[i]}
     * (par exemple {@code 9600} pour la valeur d'écriture {@code 1}).
     */
    Field choice(String key, String label, String current, String[] values, String[] labels,
            String[] aliases) {
        Field f = new Field(key, label, Type.ENUM, current);
        List<String> shown = new ArrayList<>(Arrays.asList(labels));
        f.values.addAll(Arrays.asList(values));
        int sel = -1;
        for (int i = 0; i < values.length && sel < 0; i++) {
            if (values[i].equalsIgnoreCase(f.initial)
                    || (aliases != null && aliases[i] != null && aliases[i].equalsIgnoreCase(f.initial))) {
                sel = i;
            }
        }
        f.baseline = sel >= 0 ? values[sel] : f.initial;
        if (sel < 0) {
            f.hasCurrentPlaceholder = true;
            f.values.add(0, null);
            shown.add(0, f.initial.isEmpty() ? "—" : f.initial);
            sel = 0;
        }
        container.addView(label(label));
        Spinner sp = SecViews.spinner(ctx, shown, sel);
        f.input = sp;
        container.addView(sp);
        fields.add(f);
        return f;
    }

    Field choice(String key, String label, String current, String... values) {
        return choice(key, label, current, values, values, null);
    }

    /** Valeur à envoyer ; null si rien d'envoyable (liste sur « valeur actuelle »). */
    String get(Field f) {
        switch (f.type) {
            case BOOL:
                return ((Switch) f.input).isChecked() ? "Yes" : "No";
            case ENUM:
                return f.values.get(((Spinner) f.input).getSelectedItemPosition());
            default:
                return ((EditText) f.input).getText().toString().trim();
        }
    }

    String get(String key) {
        Field f = find(key);
        return f == null ? null : get(f);
    }

    boolean changed(Field f) {
        String v = get(f);
        switch (f.type) {
            case BOOL:
                return SecDom.yes(v) != SecDom.yes(f.initial);
            case ENUM:
                return v != null && !v.equalsIgnoreCase(f.baseline);
            default:
                return !v.equals(f.initial.trim());
        }
    }

    List<Field> changedFields() {
        List<Field> out = new ArrayList<>();
        for (Field f : fields) {
            if (changed(f)) {
                out.add(f);
            }
        }
        return out;
    }

    /** Éléments {@code <CLE VALUE="…"/>} (échappés) des champs modifiés. */
    String valueElements() {
        StringBuilder b = new StringBuilder();
        for (Field f : changedFields()) {
            b.append('<').append(f.key).append(" VALUE=\"").append(RibclClient.escape(get(f))).append("\"/>");
        }
        return b.toString();
    }

    /** Libellés des champs modifiés, séparés par des virgules (texte de confirmation). */
    String changedLabels() {
        StringBuilder b = new StringBuilder();
        for (Field f : changedFields()) {
            if (b.length() > 0) {
                b.append(", ");
            }
            b.append(f.label);
        }
        return b.toString();
    }
}
