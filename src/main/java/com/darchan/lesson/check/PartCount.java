package com.darchan.lesson.check;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The parts a solution uses, counted after flattening the learner's modules: every primitive, and every instance of
 * a module the lesson provides (one part each).
 *
 * @param total    all parts
 * @param byType   parts per type, types in alphabetical order
 * @param byModule for each of the learner's modules used by the top (top first), the parts of one instance of it,
 *                 flattened, per type
 */
public record PartCount(int total, Map<String, Integer> byType, Map<String, Map<String, Integer>> byModule) {

    public PartCount {
        byType = Collections.unmodifiableMap(new LinkedHashMap<>(byType));
        Map<String, Map<String, Integer>> modules = new LinkedHashMap<>();
        byModule.forEach((k, v) -> modules.put(k, Collections.unmodifiableMap(new LinkedHashMap<>(v))));
        byModule = Collections.unmodifiableMap(modules);
    }

    public int count(String type) {
        return byType.getOrDefault(type, 0);
    }
}
