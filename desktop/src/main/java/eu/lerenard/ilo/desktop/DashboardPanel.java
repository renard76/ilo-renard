package eu.lerenard.ilo.desktop;

/** Panneau d'un onglet. */
interface DashboardPanel {
    javax.swing.JComponent component();

    /** Nouveau dernier état (thread Swing). */
    default void onSnapshot(Snapshot s) {
    }

    /** Première sélection de l'onglet ou « Actualiser » : (re)charge les données propres au panneau. */
    default void load() {
    }
}
