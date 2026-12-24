package com.darchan.lesson;

import com.darchan.netlist.Netlist;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * A lesson whose references by id have been looked up and checked ({@link LessonValidator#resolve}): what a checker
 * needs besides the lesson itself.
 *
 * @param lesson    the lesson
 * @param reference the check's reference netlist, with its {@code top} set to the module that implements the
 *                  interface, if the check has a reference
 * @param library   every module the lesson provides, with the modules they use, as one document without a top
 * @param origins   for each module of {@code library}, where it comes from ({@code lesson ch2-half-adder},
 *                  {@code this lesson}), for messages
 * @param unlocked  the provided modules the learner may place as parts (the others are only used inside them)
 */
public record ResolvedLesson(Lesson lesson, Optional<Netlist> reference, Netlist library,
                             Map<String, String> origins, Set<String> unlocked) {

    public ResolvedLesson {
        Objects.requireNonNull(lesson, "lesson");
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(library, "library");
        origins = Map.copyOf(origins);
        unlocked = Set.copyOf(unlocked);
    }
}
