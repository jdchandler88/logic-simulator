package com.darchan.lesson;

import java.util.Optional;

/**
 * What a piece of checker feedback is about. The names are stable: lesson hints are keyed by them
 * ({@code docs/LESSON_FORMAT.md}, section 8), and the JSON result carries them. Each has a built-in hint, used when
 * the lesson gives none for the situation.
 */
public enum FeedbackKind {

    /** the solution file is not a netlist document (codes NL001 to NL003) */
    INVALID_DOCUMENT("invalid_document", "The file could not be read as a circuit. It must be a netlist document"
            + " (\"format\": \"darchan-netlist\"); the message says where reading stopped."),
    /** netlist validation found an error (a code NL010 to NL023) */
    INVALID_NETLIST("invalid_netlist", "This mistake stops the circuit from being simulated. Fix it, then check"
            + " again."),
    /** a netlist validation warning or note, carried along without failing the check */
    NETLIST_NOTE("netlist_note", "This does not stop the check, but it often points at a mistake."),
    /** the top module, its ports, their directions or widths differ from the lesson's interface */
    WRONG_INTERFACE("wrong_interface", "The lesson needs a module with exactly the ports it lists: the same names,"
            + " directions and widths."),
    /** a part type the lesson does not allow */
    DISALLOWED_PART("disallowed_part", "Build it only from the parts this lesson allows."),
    /** more parts (of one type, or in total) than the lesson allows */
    TOO_MANY_PARTS("too_many_parts", "There is a smaller circuit: look for gates you can share or leave out."),
    /** the circuit never settles (a loop of gates keeps changing) */
    OSCILLATION("oscillation", "Part of your circuit never settles: a loop of gates keeps changing (a ring with an odd"
            + " number of inverting gates). Break the loop."),
    /** an output has a known value other than the one expected, or is not the expected X or Z */
    WRONG_VALUE("wrong_value", "wrong value: compare what your circuit does with the expected outputs for these"
            + " inputs."),
    /** an output is X or Z where 0 or 1 was expected */
    UNKNOWN_VALUE("unknown_value", "unknown value: something is unconnected or driven by two outputs");

    private final String json;
    private final String fallbackHint;

    FeedbackKind(String json, String fallbackHint) {
        this.json = json;
        this.fallbackHint = fallbackHint;
    }

    /** the name in lesson and result documents, e.g. {@code unknown_value} */
    public String json() {
        return json;
    }

    /** the hint shown when the lesson has none for this kind */
    public String fallbackHint() {
        return fallbackHint;
    }

    public static Optional<FeedbackKind> fromJson(String text) {
        for (FeedbackKind k : values()) {
            if (k.json.equals(text)) {
                return Optional.of(k);
            }
        }
        return Optional.empty();
    }

    @Override
    public String toString() {
        return json;
    }
}
