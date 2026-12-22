package eu.lerenard.ilo.core.kvm;

import java.io.IOException;

/** La console est déjà utilisée par un autre client. */
public class ConsoleBusyException extends IOException {
    private static final long serialVersionUID = 1L;

    private final boolean canShare;

    public ConsoleBusyException(String message, boolean canShare) {
        super(message);
        this.canShare = canShare;
    }

    /** Vrai si le mode {@link ConsoleMode#SHARE} est proposé par cette génération. */
    public boolean canShare() {
        return canShare;
    }
}
