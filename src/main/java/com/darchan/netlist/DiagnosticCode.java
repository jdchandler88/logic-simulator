package com.darchan.netlist;

/**
 * Stable diagnostic codes. A code never changes meaning once released, so tools (a lesson checker, an editor) may
 * match on it; the message text may improve. {@code NL00x} come from reading the file, the others from validation.
 * The table in {@code docs/NETLIST_FORMAT.md} lists them all.
 */
public enum DiagnosticCode {

    NL001(Severity.ERROR, "not valid JSON"),
    NL002(Severity.ERROR, "not a well-formed netlist document"),
    NL003(Severity.ERROR, "unsupported format or version"),

    NL010(Severity.ERROR, "duplicate module"),
    NL011(Severity.ERROR, "duplicate name in a module"),
    NL012(Severity.ERROR, "reserved name"),
    NL013(Severity.ERROR, "unknown part type"),
    NL014(Severity.ERROR, "top module not found"),
    NL015(Severity.ERROR, "module instantiates itself"),
    NL016(Severity.ERROR, "unknown pin"),
    NL017(Severity.ERROR, "unknown net or port"),
    NL018(Severity.ERROR, "bit out of range"),
    NL019(Severity.ERROR, "width mismatch"),
    NL020(Severity.ERROR, "bad parameter"),
    NL021(Severity.ERROR, "several drivers on one net"),
    NL022(Severity.ERROR, "input port driven from inside"),
    NL023(Severity.ERROR, "output connected to a constant"),

    NL030(Severity.WARNING, "unconnected input"),
    NL031(Severity.WARNING, "net read but never driven"),
    NL032(Severity.WARNING, "output never driven"),
    NL033(Severity.WARNING, "gate and tri-state drivers on one net"),
    NL034(Severity.WARNING, "combinational loop"),

    NL040(Severity.INFO, "unused net or input"),
    NL041(Severity.INFO, "clock passes through logic");

    private final Severity severity;
    private final String title;

    DiagnosticCode(Severity severity, String title) {
        this.severity = severity;
        this.title = title;
    }

    public Severity severity() {
        return severity;
    }

    /** a short name for the problem */
    public String title() {
        return title;
    }
}
