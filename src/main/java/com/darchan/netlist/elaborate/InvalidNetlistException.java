package com.darchan.netlist.elaborate;

import com.darchan.netlist.validate.ValidationReport;

/** The netlist has validation errors, so it cannot be simulated; {@link #report()} says what they are. */
public final class InvalidNetlistException extends IllegalArgumentException {

    private final transient ValidationReport report;

    public InvalidNetlistException(ValidationReport report) {
        super("the netlist has errors and cannot be simulated:\n" + report);
        this.report = report;
    }

    public ValidationReport report() {
        return report;
    }
}
