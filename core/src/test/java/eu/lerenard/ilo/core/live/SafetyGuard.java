package eu.lerenard.ilo.core.live;

import eu.lerenard.ilo.core.ribcl.RibclTransport;
import java.io.IOException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Enveloppe de {@link RibclTransport} utilisée par TOUS les tests en direct : lève
 * {@link ForbiddenLiveCommandException} avant d'envoyer le moindre octet si le document contient une
 * écriture ({@code MODE="write"}) ou une commande interdite sur les serveurs de laboratoire.
 *
 * <p>Seule exception : {@code SET_UID_STATUS}, et uniquement si le garde-fou a été créé par
 * {@link #allowingUidWrite(RibclTransport)} (test « UID » qui restaure la valeur initiale dans un
 * {@code finally}). Cette exception n'autorise aucun autre jeton.
 */
public final class SafetyGuard implements RibclTransport {
    private static final Pattern WRITE_MODE = Pattern.compile("MODE\\s*=\\s*[\"']\\s*write", Pattern.CASE_INSENSITIVE);
    private static final String[] FORBIDDEN = {
        "SET_HOST_POWER", "PRESS_PWR_BTN", "HOLD_PWR_BTN", "COLD_BOOT", "WARM_BOOT", "RESET_SERVER", "RESET_RIB",
        "FACTORY_DEFAULTS", "FIRMWARE", "ADD_USER", "DELETE_USER", "MOD_", "INSERT_VIRTUAL_MEDIA",
        "EJECT_VIRTUAL_MEDIA", "CLEAR_",
    };
    private static final String UID_WRITE = "SET_UID_STATUS";

    public static final class ForbiddenLiveCommandException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public ForbiddenLiveCommandException(String message) {
            super(message);
        }
    }

    private final RibclTransport delegate;
    private final boolean allowUidWrite;

    private SafetyGuard(RibclTransport delegate, boolean allowUidWrite) {
        this.delegate = delegate;
        this.allowUidWrite = allowUidWrite;
    }

    /** Garde-fou strict : lecture seule. */
    public SafetyGuard(RibclTransport delegate) {
        this(delegate, false);
    }

    /** Garde-fou pour le seul test UID : autorise {@code MODE="write"} si et seulement si c'est {@code SET_UID_STATUS}. */
    public static SafetyGuard allowingUidWrite(RibclTransport delegate) {
        return new SafetyGuard(delegate, true);
    }

    /** Lève {@link ForbiddenLiveCommandException} si le document ne doit pas être envoyé. */
    public void check(String ribclBody) {
        String upper = ribclBody.toUpperCase(Locale.ROOT);
        for (String token : FORBIDDEN) {
            if (upper.contains(token)) {
                throw new ForbiddenLiveCommandException("Commande interdite sur les serveurs de test : " + token);
            }
        }
        java.util.regex.Matcher m = WRITE_MODE.matcher(ribclBody);
        if (m.find()) {
            boolean single = !m.find();
            boolean uidOnly = allowUidWrite && single && upper.contains(UID_WRITE);
            if (!uidOnly) {
                throw new ForbiddenLiveCommandException("Écriture (MODE=\"write\") interdite sur les serveurs de test");
            }
        }
    }

    @Override
    public String exchange(String ribclBody) throws IOException {
        check(ribclBody);
        return delegate.exchange(ribclBody);
    }
}
