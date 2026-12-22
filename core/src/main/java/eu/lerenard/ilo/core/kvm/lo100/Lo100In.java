package eu.lerenard.ilo.core.kvm.lo100;

import eu.lerenard.ilo.core.i18n.Messages;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;

/**
 * Lecture petit-boutiste bloquante du flux serveur → client du protocole Mahogany. Les délais de lecture de la
 * socket ({@link SocketTimeoutException}) sont absorbés tant que la liveness fournie est vrai, comme l'applet
 * ({@code JavaInStream.read}).
 */
final class Lo100In {
    private final InputStream in;
    private final BooleanSupplier alive;
    private final byte[] one = new byte[1];

    Lo100In(InputStream in, BooleanSupplier alive) {
        this.in = new BufferedInputStream(in, 16 * 1024);
        this.alive = alive;
    }

    /** Premier octet d'un message ; {@code -1} à la fin propre du flux ou si la console est fermée. */
    int firstByte() throws IOException {
        while (true) {
            int n;
            try {
                n = in.read(one, 0, 1);
            } catch (SocketTimeoutException e) {
                if (!alive.getAsBoolean()) {
                    return -1;
                }
                continue;
            }
            if (n < 0) {
                return -1;
            }
            if (n == 1) {
                return one[0] & 0xFF;
            }
        }
    }

    void readFully(byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            int n;
            try {
                n = in.read(b, off, len);
            } catch (SocketTimeoutException e) {
                if (!alive.getAsBoolean()) {
                    throw new EOFException(Messages.t("kvm.lo100.console_closed"));
                }
                continue;
            }
            if (n < 0) {
                throw new EOFException("flux console interrompu au milieu d'un message");
            }
            off += n;
            len -= n;
        }
    }

    byte[] bytes(int len) throws IOException {
        if (len < 0 || len > (64 << 20)) {
            throw new IOException("longueur de message invraisemblable : " + len);
        }
        byte[] b = new byte[len];
        readFully(b, 0, len);
        return b;
    }

    void skip(int len) throws IOException {
        bytes(len);
    }

    int u8() throws IOException {
        readFully(one, 0, 1);
        return one[0] & 0xFF;
    }

    int u16() throws IOException {
        int a = u8();
        return a | u8() << 8;
    }

    int i32() throws IOException {
        int a = u8();
        int b = u8();
        int c = u8();
        return a | b << 8 | c << 16 | u8() << 24;
    }

    String string(int len) throws IOException {
        return new String(bytes(len), StandardCharsets.ISO_8859_1);
    }
}
