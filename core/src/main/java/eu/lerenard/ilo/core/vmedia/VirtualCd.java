package eu.lerenard.ilo.core.vmedia;

import java.io.Closeable;

/** Montage temporaire d'une image CD/DVD locale en lecture seule. */
public interface VirtualCd extends Closeable {
    interface Listener {
        void onConnected();

        /** Nombre total d'octets de l'image lus par l'hôte. */
        void onProgress(long bytesRead);

        /** {@code reasonOrNull} est nul lors d'une fermeture normale. */
        void onClosed(String reasonOrNull);
    }

    boolean isOpen();

    long bytesRead();

    /** Détails techniques (dernières commandes SCSI) pour comprendre une coupure ; vide si non disponible. */
    default String diagnostics() {
        return "";
    }

    /** Démonte l'image et libère les ressources. */
    @Override
    void close();
}
