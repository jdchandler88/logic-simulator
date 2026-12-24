package com.darchan.lesson.check;

import com.darchan.lesson.Check;
import com.darchan.lesson.FeedbackKind;
import com.darchan.netlist.Severity;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One item of feedback from a check.
 *
 * @param kind     what it is about; lesson hints are keyed by it
 * @param severity {@code error} items make the check fail; {@code warning} and {@code info} items are notes
 * @param message  what happened, in plain words
 * @param hint     what to do about it: the lesson's hint for the situation, or the built-in one for the kind
 * @param code     the netlist diagnostic code ({@code NL030}), for netlist findings
 * @param location where: a netlist location ({@code not_gate/n1.in1}), a JSON path in the solution file, or an
 *                 output port
 * @param step     the step (1 = first) of the check, for failures found while simulating
 * @param cycle    clock cycles completed by the end of that step, for a lesson with a clock
 * @param inputs   the inputs at that step, in interface order
 * @param outputs  every compared output at that step, expected and actual
 * @param wave     the last few steps up to this one (the first failing step only)
 */
public record Feedback(FeedbackKind kind, Severity severity, String message, String hint, Optional<String> code,
                       Optional<String> location, Optional<Integer> step, Optional<Integer> cycle,
                       List<Check.Assignment> inputs, List<OutputCheck> outputs, Optional<Waveform> wave) {

    public Feedback {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(hint, "hint");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(step, "step");
        Objects.requireNonNull(cycle, "cycle");
        inputs = List.copyOf(inputs);
        outputs = List.copyOf(outputs);
        Objects.requireNonNull(wave, "wave");
    }

    /** an item without simulation data */
    static Feedback of(FeedbackKind kind, Severity severity, String message, String hint, Optional<String> code,
                       Optional<String> location) {
        return new Feedback(kind, severity, message, hint, code, location, Optional.empty(), Optional.empty(),
                List.of(), List.of(), Optional.empty());
    }

    public boolean isError() {
        return severity == Severity.ERROR;
    }
}
