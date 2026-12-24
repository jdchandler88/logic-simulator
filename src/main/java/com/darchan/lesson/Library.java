package com.darchan.lesson;

import com.darchan.netlist.Module;

import java.util.List;

/**
 * The modules a lesson provides to the learner, in addition to the primitives: the parts unlocked by earlier lessons
 * and modules defined in the lesson itself. A provided module is a part the learner places, not something they edit.
 *
 * @param lessons ids of earlier lessons whose unlocked modules are provided (each lesson's reference implements them)
 * @param modules modules defined in the lesson, in the netlist module syntax
 */
public record Library(List<String> lessons, List<Module> modules) {

    public static final Library EMPTY = new Library(List.of(), List.of());

    public Library {
        lessons = List.copyOf(lessons);
        modules = List.copyOf(modules);
    }

    public boolean isEmpty() {
        return lessons.isEmpty() && modules.isEmpty();
    }
}
