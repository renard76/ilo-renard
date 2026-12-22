package eu.lerenard.ilo.core.model;

import eu.lerenard.ilo.core.IloException;

/**
 * Une commande RIBCL a répondu par un statut non nul (ou une réponse inexploitable). Les statuts
 * {@code 0x0001} (erreur de syntaxe) et {@code 0x003C} (fonction non prise en charge) signifient que
 * cette iLO ne connaît pas la commande : voir {@link #isUnsupported()}.
 */
public class CommandFailedException extends IloException {
    private static final long serialVersionUID = 1L;

    private final String code;

    public CommandFailedException(String code, String message) {
        super(message == null || message.isEmpty() ? "Erreur RIBCL " + code : message);
        this.code = code;
    }

    /** Code de statut RIBCL ({@code 0x0001}, …) ou {@code null} pour une réponse mal formée. */
    public String code() {
        return code;
    }

    /** Vrai pour {@code 0x0001} et {@code 0x003C} : « non pris en charge par cette iLO ». */
    public boolean isUnsupported() {
        return "0x0001".equalsIgnoreCase(code) || "0x003C".equalsIgnoreCase(code);
    }
}
