package com.darchan.netlist;

import java.util.Objects;

/**
 * One finding about a netlist.
 *
 * @param severity error, warning or info (normally {@link DiagnosticCode#severity()})
 * @param code     stable code such as {@code NL013}
 * @param location where (module/instance/pin/bit)
 * @param message  a plain-English explanation a beginner can act on
 */
public record Diagnostic(Severity severity, DiagnosticCode code, Location location, String message) {

    public Diagnostic {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(message, "message");
    }

    public static Diagnostic of(DiagnosticCode code, Location location, String message) {
        return new Diagnostic(code.severity(), code, location, message);
    }

    /** {@code error NL013 adder8/fa3: ...} */
    @Override
    public String toString() {
        return severity.label() + " " + code + " " + location + ": " + message;
    }
}
