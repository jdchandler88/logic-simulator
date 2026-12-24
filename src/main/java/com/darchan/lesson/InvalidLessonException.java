package com.darchan.lesson;

import java.util.List;

/** A lesson with authoring mistakes ({@link LessonValidator}); it cannot be used to check circuits. */
public final class InvalidLessonException extends IllegalArgumentException {

    private final List<String> problems;

    public InvalidLessonException(String lessonId, List<String> problems) {
        super("lesson " + lessonId + " has " + problems.size() + (problems.size() == 1 ? " problem" : " problems")
                + ":\n  " + String.join("\n  ", problems));
        this.problems = List.copyOf(problems);
    }

    /** one line per problem: {@code path: what is wrong} */
    public List<String> problems() {
        return problems;
    }
}
