package com.darchan.lesson.check;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The outcome of checking a solution against a lesson. Plain data; {@link CheckResultWriter} writes it as JSON and
 * {@link CheckReport} as text. Deterministic: the same lesson and solution always give an equal result.
 *
 * @param lesson  the lesson id
 * @param passed  true if every stage passed
 * @param stage   the stage the check stopped at ({@link Stage#CHECK} when it passed)
 * @param message one sentence summing up the outcome
 * @param steps   how many steps the check stage ran and how many failed, once it ran
 * @param parts   the parts the solution uses, once the parts stage ran
 * @param items   feedback: errors first (the first failing step first), then notes, at most
 *                {@link CheckOptions#maxItems()}
 * @param omitted items left out because of that limit
 */
public record CheckResult(String lesson, boolean passed, Stage stage, String message, Optional<Steps> steps,
                          Optional<PartCount> parts, List<Feedback> items, int omitted) {

    /** value of the {@code format} member of the JSON result */
    public static final String FORMAT = "darchan-check-result";

    /** the result format version */
    public static final int VERSION = 1;

    /**
     * Step counts of the check stage.
     *
     * @param unit   what a step is called in messages: {@code row} for a truth table, else {@code step}
     * @param total  steps the check has
     * @param run    steps run (fewer if the check stopped early)
     * @param failed failing steps among them
     */
    public record Steps(String unit, int total, int run, int failed) {
    }

    public CheckResult {
        Objects.requireNonNull(lesson, "lesson");
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(steps, "steps");
        Objects.requireNonNull(parts, "parts");
        items = List.copyOf(items);
    }

    /** the error items (those that made the check fail) */
    public List<Feedback> errors() {
        return items.stream().filter(Feedback::isError).toList();
    }
}
