package eu.lerenard.ilo.core;

/** Génération de contrôleur de gestion prise en charge. */
public enum Generation {
    ILO2,
    ILO3,
    /** HP Lights-Out 100 (ML150 G6 et voisins) : IPMI 2.0 sur UDP 623, ni RIBCL, ni TLS, ni console web. */
    LO100;

    private static final Generation[] ILOS = {ILO2, ILO3};

    /** Vrai pour iLO 2 et iLO 3 (RIBCL sur TLS hérité) ; faux pour le LO100. */
    public boolean isIlo() {
        return this != LO100;
    }

    /** Les générations iLO (RIBCL), sans le LO100. Nouveau tableau à chaque appel. */
    public static Generation[] ilos() {
        return ILOS.clone();
    }
}
