package com.darchan.lesson.check;

import com.darchan.lesson.Check;
import com.darchan.lesson.FeedbackKind;
import com.darchan.lesson.Hint;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chooses the hint for a feedback item and fills in its placeholders ({@code docs/LESSON_FORMAT.md}, section 8).
 */
final class Hints {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-z]+)}");

    /** what a hint's placeholders refer to */
    record Context(List<Check.Assignment> inputs, List<OutputCheck> outputs, Optional<Integer> step,
                   Optional<Integer> cycle) {

        static final Context NONE = new Context(List.of(), List.of(), Optional.empty(), Optional.empty());
    }

    private Hints() {
    }

    /**
     * The text of the most specific lesson hint that applies (most keys, then first), or the kind's built-in hint,
     * with placeholders filled in.
     *
     * @param ports the ports the item is about (the failing outputs first); a hint keyed by a port applies if its
     *              port is one of them
     */
    static String resolve(List<Hint> hints, FeedbackKind kind, Optional<String> code, List<String> ports,
                          Context context) {
        Hint best = null;
        for (Hint h : hints) {
            boolean applies = h.kind().map(k -> k == kind).orElse(true) && h.code().map(c -> code.equals(
                    Optional.of(c))).orElse(true) && h.port().map(ports::contains).orElse(true);
            if (applies && (best == null || h.specificity() > best.specificity())) {
                best = h;
            }
        }
        String text = best == null ? kind.fallbackHint() : best.text();
        Optional<String> port = best == null ? Optional.empty() : best.port();
        return fill(text, port.or(() -> ports.stream().findFirst()), context);
    }

    static String fill(String text, Optional<String> port, Context context) {
        Optional<OutputCheck> output = context.outputs().stream().filter(o -> port.equals(Optional.of(o.port())))
                .findFirst();
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String value = switch (m.group(1)) {
                case "port" -> port.orElse("?");
                case "expected" -> output.map(o -> o.expected().toString()).orElse("?");
                case "actual" -> output.map(o -> o.actual().toString()).orElse("?");
                case "inputs" -> context.inputs().isEmpty() ? "?" : inputs(context.inputs());
                case "step" -> context.step().map(String::valueOf).orElse("?");
                case "cycle" -> context.cycle().or(context::step).map(String::valueOf).orElse("?");
                default -> m.group();
            };
            m.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** {@code a=1, b=0} */
    static String inputs(List<Check.Assignment> inputs) {
        return String.join(", ", inputs.stream().map(a -> a.port() + "=" + a.value()).toList());
    }
}
