package com.darchan.lesson;

import com.darchan.netlist.Netlist;
import com.darchan.netlist.json.JsonValue;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A lesson: a goal, the interface the learner's circuit must have, the parts it may use, how it is checked, and hints.
 * The file format is specified in {@code docs/LESSON_FORMAT.md}; {@link LessonReader} and {@link LessonWriter} convert
 * between files and this model, {@link LessonValidator} finds authoring mistakes, and
 * {@code com.darchan.lesson.check.LessonChecker} checks a learner's netlist against a lesson. The model is plain
 * immutable data.
 *
 * @param version format version, {@value #VERSION}
 * @param id      stable id, also the file name ({@code ch1-not.json}); later lessons refer to it
 * @param title   short title
 * @param chapter chapter number, from 1
 * @param meta    free-form data for tools; ignored by the checker, kept on round trip
 * @param goal    what to build, as short Markdown
 * @param iface   the required interface
 * @param parts   which parts may be used, if restricted
 * @param starter the circuit the learner starts from, if any
 * @param library modules provided to the learner
 * @param check   how the circuit is checked
 * @param hints   advice for failures
 * @param unlocks module names that solving the lesson unlocks as parts
 */
public record Lesson(int version, String id, String title, int chapter, JsonValue.Obj meta, String goal,
                     LessonInterface iface, Optional<PartRules> parts, Optional<Netlist> starter, Library library,
                     Check check, List<Hint> hints, List<String> unlocks) {

    /** value of the {@code format} member of every lesson document */
    public static final String FORMAT = "darchan-lesson";

    /** the format version this implementation reads and writes */
    public static final int VERSION = 1;

    public Lesson {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(title, "title");
        meta = meta == null ? JsonValue.Obj.EMPTY : meta;
        Objects.requireNonNull(goal, "goal");
        Objects.requireNonNull(iface, "iface");
        Objects.requireNonNull(parts, "parts");
        Objects.requireNonNull(starter, "starter");
        library = library == null ? Library.EMPTY : library;
        Objects.requireNonNull(check, "check");
        hints = List.copyOf(hints);
        unlocks = List.copyOf(unlocks);
    }
}
