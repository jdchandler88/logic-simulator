package com.darchan.netlist;

/**
 * The text is not a netlist document this reader accepts: malformed JSON ({@link DiagnosticCode#NL001}), a
 * document whose structure does not match the format ({@link DiagnosticCode#NL002}), or an unsupported format
 * version ({@link DiagnosticCode#NL003}). {@link #diagnostic()} gives it in the same form as validation results.
 */
public final class NetlistFormatException extends IllegalArgumentException {

    private final transient Diagnostic diagnostic;

    public NetlistFormatException(DiagnosticCode code, Location location, String message) {
        super(location + ": " + message);
        this.diagnostic = Diagnostic.of(code, location, message);
    }

    public Diagnostic diagnostic() {
        return diagnostic;
    }
}
