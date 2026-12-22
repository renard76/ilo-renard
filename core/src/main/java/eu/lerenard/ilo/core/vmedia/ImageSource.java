package eu.lerenard.ilo.core.vmedia;

import java.io.Closeable;
import java.io.IOException;

/** Image disque (ISO) lisible à une position donnée, toujours en lecture seule. */
public interface ImageSource extends Closeable {
    /** Taille en octets. */
    long length();

    /**
     * Lit au plus {@code len} octets à partir de {@code pos} ; renvoie le nombre d'octets lus, ou -1 en fin
     * d'image.
     */
    int read(long pos, byte[] b, int off, int len) throws IOException;

    @Override
    void close() throws IOException;
}
