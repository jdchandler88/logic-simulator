package com.darchan.lesson;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Which parts a solution may use, and how many. Parts are counted after flattening the learner's own modules: every
 * primitive counts, and so does every instance of a module the lesson provides (it is one part, not looked into).
 *
 * @param allow    the part types allowed, each with an optional maximum; empty means every type is allowed
 * @param maxTotal the most parts in total, if limited
 */
public record PartRules(List<Limit> allow, Optional<Integer> maxTotal) {

    /**
     * One allowed part type.
     *
     * @param type a primitive name ({@code NAND}) or the name of a module the lesson provides
     * @param max  the most instances of it, if limited
     */
    public record Limit(String type, Optional<Integer> max) {
        public Limit {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(max, "max");
        }
    }

    public PartRules {
        allow = List.copyOf(allow);
        Objects.requireNonNull(maxTotal, "maxTotal");
    }

    /** true if parts of {@code type} may be used at all */
    public boolean allows(String type) {
        return allow.isEmpty() || limit(type).isPresent();
    }

    public Optional<Limit> limit(String type) {
        return allow.stream().filter(l -> l.type().equals(type)).findFirst();
    }
}
