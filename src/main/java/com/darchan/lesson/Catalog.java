package com.darchan.lesson;

import com.darchan.netlist.Netlist;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * Where a lesson's references by id are looked up: earlier lessons (whose unlocked modules a lesson's
 * {@code library} provides) and netlist libraries (a reference {@code {"library": "arith"}}). A host application
 * supplies its own; {@link #resources()} reads this repository's {@code lessons/} and {@code netlist/lib/}
 * resources.
 */
public interface Catalog {

    /** the lesson with this id, if known */
    Optional<Lesson> lesson(String id);

    /** the netlist library document with this id, if known */
    Optional<Netlist> library(String id);

    /** this catalog, then {@code other} for ids this one does not know */
    default Catalog orElse(Catalog other) {
        Catalog self = this;
        return new Catalog() {
            @Override
            public Optional<Lesson> lesson(String id) {
                return self.lesson(id).or(() -> other.lesson(id));
            }

            @Override
            public Optional<Netlist> library(String id) {
                return self.library(id).or(() -> other.library(id));
            }
        };
    }

    /** a fixed set of lessons and libraries, by id */
    static Catalog of(Map<String, Lesson> lessons, Map<String, Netlist> libraries) {
        Map<String, Lesson> l = Map.copyOf(lessons);
        Map<String, Netlist> n = Map.copyOf(libraries);
        return new Catalog() {
            @Override
            public Optional<Lesson> lesson(String id) {
                return Optional.ofNullable(l.get(id));
            }

            @Override
            public Optional<Netlist> library(String id) {
                return Optional.ofNullable(n.get(id));
            }
        };
    }

    /** the class path: lesson {@code id} is {@code /lessons/id.json}, library {@code id} is {@code /netlist/lib/id.json} */
    static Catalog resources() {
        return new ResourceCatalog(null);
    }

    /** lessons from {@code dir/id.json} first, then {@link #resources()} */
    static Catalog directory(Path dir) {
        return new ResourceCatalog(dir);
    }
}
