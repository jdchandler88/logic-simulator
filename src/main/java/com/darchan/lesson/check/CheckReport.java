package com.darchan.lesson.check;

import com.darchan.lesson.Value;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Formats a {@link CheckResult} as text for a terminal:
 *
 * <pre>
 * FAIL ch1-not at the check stage: 1 of 2 rows is wrong; the first is row 2.
 * error unknown_value y: At row 2 (a=1), output y is X but 0 was expected.
 *   hint: ...
 *   outputs: y = X, expected 0 (unknown)
 *   waveform:
 *     row         1  2
 *     a           0  1
 *     y           1  X
 *     y expected  1  0
 * </pre>
 */
public final class CheckReport {

    private CheckReport() {
    }

    public static String format(CheckResult r) {
        StringBuilder sb = new StringBuilder();
        sb.append(r.passed() ? "PASS " + r.lesson() + ": " : "FAIL " + r.lesson() + " at the " + r.stage().json()
                + " stage: ").append(r.message()).append('\n');
        String unit = r.steps().map(CheckResult.Steps::unit).orElse("step");
        for (Feedback f : r.items()) {
            item(f, unit, sb);
        }
        if (r.omitted() > 0) {
            sb.append("(").append(r.omitted()).append(" more ").append(r.omitted() == 1 ? "item" : "items")
                    .append(" not shown)\n");
        }
        r.parts().ifPresent(p -> {
            sb.append("parts: ").append(p.total()).append(p.byType().isEmpty() ? "" : " (" + counts(p.byType())
                    + ")");
            List<String> modules = new ArrayList<>();
            p.byModule().forEach((m, c) -> modules.add(m + ": " + (c.isEmpty() ? "none" : counts(c))));
            sb.append("; per module: ").append(String.join("; ", modules)).append('\n');
        });
        return sb.toString();
    }

    private static String counts(Map<String, Integer> counts) {
        List<String> parts = new ArrayList<>();
        counts.forEach((type, n) -> parts.add(type + " " + n));
        return String.join(", ", parts);
    }

    private static void item(Feedback f, String unit, StringBuilder sb) {
        sb.append(f.severity().label()).append(' ').append(f.kind().json());
        f.code().ifPresent(c -> sb.append(' ').append(c));
        f.location().ifPresent(l -> sb.append(' ').append(l));
        sb.append(": ").append(f.message()).append('\n');
        sb.append("  hint: ").append(f.hint()).append('\n');
        if (!f.outputs().isEmpty()) {
            List<String> outputs = new ArrayList<>();
            for (OutputCheck o : f.outputs()) {
                outputs.add(o.port() + " = " + o.actual() + ", expected " + o.expected() + " (" + o.status().json()
                        + ")");
            }
            sb.append("  outputs: ").append(String.join("; ", outputs)).append('\n');
        }
        f.wave().ifPresent(w -> wave(w, unit, sb));
    }

    private static void wave(Waveform w, String unit, StringBuilder sb) {
        List<List<String>> rows = new ArrayList<>();
        rows.add(row(unit, w.steps().stream().map(String::valueOf).toList()));
        if (!w.ticks().isEmpty()) {
            rows.add(row("clock", w.ticks().stream().map(t -> t ? "tick" : "-").toList()));
        }
        for (Waveform.Signal s : w.signals()) {
            rows.add(row(s.name(), s.values().stream().map(Value::toString).toList()));
            if (!s.expected().isEmpty()) {
                rows.add(row(s.name() + " expected", s.expected().stream().map(Value::toString).toList()));
            }
        }
        int columns = rows.get(0).size();
        int[] widths = new int[columns];
        for (List<String> r : rows) {
            for (int c = 0; c < columns; c++) {
                widths[c] = Math.max(widths[c], r.get(c).length());
            }
        }
        sb.append("  waveform:\n");
        for (List<String> r : rows) {
            StringBuilder line = new StringBuilder("    ");
            for (int c = 0; c < columns; c++) {
                String cell = r.get(c);
                line.append(cell).append(" ".repeat(widths[c] - cell.length() + 2));
            }
            sb.append(line.toString().stripTrailing()).append('\n');
        }
    }

    private static List<String> row(String label, List<String> cells) {
        List<String> r = new ArrayList<>();
        r.add(label);
        r.addAll(cells);
        return r;
    }
}
