package com.darchan.netlist;

/** How serious a {@link Diagnostic} is. */
public enum Severity {

    /** the netlist cannot be simulated as it is */
    ERROR,
    /** it can be simulated, but probably does not do what was meant (e.g. an input reads as X) */
    WARNING,
    /** worth knowing, often harmless (e.g. a net nothing reads) */
    INFO;

    /** lower-case name for reports */
    public String label() {
        return name().toLowerCase();
    }
}
