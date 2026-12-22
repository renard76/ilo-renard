package eu.lerenard.ilo.core;

import java.io.IOException;

/** Erreur de communication ou de protocole avec un iLO. */
public class IloException extends IOException {
    private static final long serialVersionUID = 1L;

    public IloException(String message) {
        super(message);
    }

    public IloException(String message, Throwable cause) {
        super(message, cause);
    }
}
