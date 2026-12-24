package com.darchan.lesson.check;

import com.darchan.netlist.Instance;
import com.darchan.netlist.Module;
import com.darchan.netlist.Netlist;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Counts parts after flattening the learner's modules: primitives and instances of provided modules count, the
 * learner's own modules are looked into.
 */
final class Parts {

    private final Netlist netlist;
    private final Set<String> provided;
    private final Map<String, Map<String, Integer>> flat = new HashMap<>();

    /**
     * @param netlist  the learner's netlist with the provided modules
     * @param provided names of the provided modules
     */
    Parts(Netlist netlist, Set<String> provided) {
        this.netlist = netlist;
        this.provided = provided;
    }

    /** true if instances of {@code type} are counted as parts (a primitive or a provided module) */
    boolean isPart(String type) {
        return provided.contains(type) || netlist.module(type).isEmpty();
    }

    PartCount count(String top) {
        Map<String, Integer> total = new TreeMap<>(flatten(top));
        Map<String, Map<String, Integer>> byModule = new LinkedHashMap<>();
        byModule(top, byModule);
        return new PartCount(total.values().stream().mapToInt(Integer::intValue).sum(), total, byModule);
    }

    private void byModule(String name, Map<String, Map<String, Integer>> out) {
        if (out.containsKey(name)) {
            return;
        }
        out.put(name, new TreeMap<>(flatten(name)));
        for (Instance i : netlist.module(name).orElseThrow().instances()) {
            if (!isPart(i.type())) {
                byModule(i.type(), out);
            }
        }
    }

    /** the parts of one instance of learner module {@code name}, flattened (validation has ruled out recursion) */
    Map<String, Integer> flatten(String name) {
        Map<String, Integer> done = flat.get(name);
        if (done != null) {
            return done;
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        Module m = netlist.module(name).orElseThrow();
        for (Instance i : m.instances()) {
            if (isPart(i.type())) {
                counts.merge(i.type(), 1, Integer::sum);
            } else {
                flatten(i.type()).forEach((type, n) -> counts.merge(type, n, Integer::sum));
            }
        }
        flat.put(name, counts);
        return counts;
    }
}
