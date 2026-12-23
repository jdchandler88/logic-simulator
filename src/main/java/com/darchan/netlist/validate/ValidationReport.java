package com.darchan.netlist.validate;

import com.darchan.netlist.Diagnostic;
import com.darchan.netlist.Severity;

import java.util.List;

/**
 * The result of validating a netlist: every finding, in a stable order (document-level findings first, then module by
 * module in document order).
 */
public record ValidationReport(List<Diagnostic> diagnostics) {

    public ValidationReport {
        diagnostics = List.copyOf(diagnostics);
    }

    /** true if there is at least one {@link Severity#ERROR}: the netlist cannot be simulated */
    public boolean hasErrors() {
        return count(Severity.ERROR) > 0;
    }

    public long count(Severity severity) {
        return diagnostics.stream().filter(d -> d.severity() == severity).count();
    }

    public List<Diagnostic> errors() {
        return of(Severity.ERROR);
    }

    public List<Diagnostic> warnings() {
        return of(Severity.WARNING);
    }

    public List<Diagnostic> infos() {
        return of(Severity.INFO);
    }

    private List<Diagnostic> of(Severity severity) {
        return diagnostics.stream().filter(d -> d.severity() == severity).toList();
    }

    /** e.g. {@code 2 errors, 1 warning, 0 notes} */
    public String summary() {
        return plural(count(Severity.ERROR), "error") + ", " + plural(count(Severity.WARNING), "warning") + ", "
                + plural(count(Severity.INFO), "note");
    }

    private static String plural(long n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }

    /** one line per diagnostic, then the summary */
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (Diagnostic d : diagnostics) {
            sb.append(d).append('\n');
        }
        return sb.append(summary()).toString();
    }
}
