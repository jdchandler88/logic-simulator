package com.darchan.lesson;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Advice the lesson gives for one kind of failure. A hint applies to a piece of feedback when every key it gives
 * matches: the feedback kind, the netlist diagnostic code ({@code NL030}), the port. When several apply, the one with
 * the most keys wins, then the first. The text may contain the placeholders {@code {port}}, {@code {expected}},
 * {@code {actual}}, {@code {inputs}}, {@code {cycle}} and {@code {step}}.
 *
 * @param kind the feedback kind, if keyed by it
 * @param code a netlist diagnostic code such as {@code NL030}, if keyed by it
 * @param port a port of the interface, if keyed by it
 * @param text the advice
 */
public record Hint(Optional<FeedbackKind> kind, Optional<String> code, Optional<String> port, String text) {

    /** the placeholders a hint text may use */
    public static final List<String> PLACEHOLDERS = List.of("port", "expected", "actual",
            "inputs", "cycle", "step");

    public Hint {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(port, "port");
        Objects.requireNonNull(text, "text");
    }

    /** the number of keys given */
    public int specificity() {
        return (kind.isPresent() ? 1 : 0) + (code.isPresent() ? 1 : 0) + (port.isPresent() ? 1 : 0);
    }
}
