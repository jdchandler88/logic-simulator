package com.darchan.netlist;

import java.util.Objects;

/**
 * One pin of an instance and what it is connected to.
 *
 * @param pin    the pin: a port name of the instantiated module, or a pin of the primitive
 * @param signal a net or port of the enclosing module (or a slice, constant or concatenation)
 */
public record Connection(String pin, Signal signal) {

    public Connection {
        Objects.requireNonNull(pin, "pin");
        Objects.requireNonNull(signal, "signal");
    }

    /** parses {@code signal} ({@link Signal#parse}) */
    public static Connection of(String pin, String signal) {
        return new Connection(pin, Signal.parse(signal));
    }
}
