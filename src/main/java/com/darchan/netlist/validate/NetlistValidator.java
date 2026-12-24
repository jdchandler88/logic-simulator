package com.darchan.netlist.validate;

import com.darchan.netlist.Diagnostic;
import com.darchan.netlist.DiagnosticCode;
import com.darchan.netlist.Instance;
import com.darchan.netlist.Location;
import com.darchan.netlist.Module;
import com.darchan.netlist.Names;
import com.darchan.netlist.Netlist;
import com.darchan.netlist.Primitive;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Checks a {@link Netlist} for everything that makes it wrong or suspicious, and explains each finding in words a
 * beginner can act on. Every finding has a severity, a stable code ({@link DiagnosticCode}) and a location
 * (module/instance/pin/bit). Errors mean the netlist cannot be simulated; warnings and notes do not stop it.
 *
 * <ul>
 *   <li>Document: duplicate modules (NL010), a module named like a primitive (NL012), a missing top module (NL014), a
 *       module that contains itself directly or through others (NL015, with the chain).</li>
 *   <li>Names: duplicates within a module (NL011), the reserved names X and Z (NL012).</li>
 *   <li>Instances: unknown types (NL013), unknown pins (NL016), unknown nets (NL017), bits out of range (NL018),
 *       width mismatches (NL019), bad parameters (NL020), unconnected inputs (NL030, they read as X).</li>
 *   <li>Nets, bit by bit: several ordinary drivers (NL021), an input port driven from inside (NL022), an output
 *       connected to a constant (NL023), a gate and tri-state buffers on one net (NL033), a net read but never driven
 *       (NL031), an output never driven (NL032), nets and inputs nothing reads (NL040).</li>
 *   <li>Structure: combinational loops, with the loop's path, also through submodules (NL034); clocks that pass
 *       through logic, also into submodules (NL041).</li>
 * </ul>
 * Every module of the document is checked, whether or not the top module uses it. Neighbouring bits with the same
 * finding are reported once, as a range.
 */
public final class NetlistValidator {

    private NetlistValidator() {
    }

    /** validates the document with its own {@code top} (if any) as the top module */
    public static ValidationReport validate(Netlist netlist) {
        return validate(netlist, netlist.top().orElse(null));
    }

    /**
     * @param top the module to treat as the top (overriding the document's), or null for none
     */
    public static ValidationReport validate(Netlist netlist, String top) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        Map<String, Module> first = new LinkedHashMap<>();
        Map<String, Integer> count = new HashMap<>();
        for (Module m : netlist.modules()) {
            if (Primitive.byName(m.name()).isPresent()) {
                diagnostics.add(Diagnostic.of(DiagnosticCode.NL012, Location.module(m.name()), "a module cannot be"
                        + " called \"" + m.name() + "\": that is the name of a primitive. Rename the module."));
            }
            int n = count.merge(m.name(), 1, Integer::sum);
            if (n == 2) {
                diagnostics.add(Diagnostic.of(DiagnosticCode.NL010, Location.module(m.name()), "module \"" + m.name()
                        + "\" is defined more than once; every module needs its own name. Rename or delete the"
                        + " extra definition."));
            }
            first.putIfAbsent(m.name(), m);
        }
        if (top != null && !first.containsKey(top)) {
            String hint = Names.closest(top, first.keySet()).map(s -> " Did you mean \"" + s + "\"?").orElse("");
            diagnostics.add(Diagnostic.of(DiagnosticCode.NL014, Location.document(), "there is no module \"" + top
                    + "\" to use as the top module." + hint + (first.isEmpty() ? " The document defines no modules."
                    : " Modules: " + String.join(", ", first.keySet()) + ".")));
        }
        List<String> typeNames = new ArrayList<>(first.keySet());
        typeNames.addAll(Primitive.names());

        new Walk(first, typeNames, diagnostics).run(netlist.modules());
        return new ValidationReport(diagnostics);
    }

    /** depth-first walk over the module hierarchy: finds recursion and checks modules children first */
    private static final class Walk {
        private final Map<String, Module> modules;
        private final List<String> typeNames;
        private final List<Diagnostic> documentLevel;
        private final Map<String, ModuleSummary> summaries = new HashMap<>();
        private final Map<Module, List<Diagnostic>> perModule = new IdentityHashMap<>();
        private final Set<String> done = new HashSet<>();
        private final List<String> stack = new ArrayList<>();
        private final List<String> stackVia = new ArrayList<>();
        private final Set<String> cyclesReported = new HashSet<>();
        private final Map<String, List<Diagnostic>> recursion = new HashMap<>();

        Walk(Map<String, Module> modules, List<String> typeNames, List<Diagnostic> documentLevel) {
            this.modules = modules;
            this.typeNames = typeNames;
            this.documentLevel = documentLevel;
        }

        void run(List<Module> all) {
            for (Module m : modules.values()) {
                visit(m);
            }
            for (Module m : all) {
                if (!perModule.containsKey(m)) {
                    check(m); // an extra definition with a duplicate name
                }
            }
            for (Module m : all) {
                documentLevel.addAll(recursion.getOrDefault(m.name(), List.of()));
                recursion.remove(m.name());
                documentLevel.addAll(perModule.get(m));
            }
        }

        private void visit(Module m) {
            if (done.contains(m.name())) {
                return;
            }
            stack.add(m.name());
            for (Instance i : m.instances()) {
                Optional<Module> sub = Optional.ofNullable(modules.get(i.type()));
                if (sub.isEmpty() || done.contains(i.type())) {
                    continue;
                }
                int at = stack.indexOf(i.type());
                if (at >= 0) {
                    stackVia.add(i.name());
                    recursion(at);
                    stackVia.remove(stackVia.size() - 1);
                    continue;
                }
                stackVia.add(i.name());
                visit(sub.get());
                stackVia.remove(stackVia.size() - 1);
            }
            stack.remove(stack.size() - 1);
            done.add(m.name());
            check(m);
        }

        /** the chain stack[at..] instantiates stack[at] again */
        private void recursion(int at) {
            List<String> chain = new ArrayList<>(stack.subList(at, stack.size()));
            List<String> sorted = new ArrayList<>(chain);
            sorted.sort(null);
            if (!cyclesReported.add(String.join(",", sorted))) {
                return;
            }
            StringBuilder path = new StringBuilder();
            for (String name : chain) {
                path.append(name).append(" \u2192 ");
            }
            path.append(chain.get(0));
            String start = chain.get(0);
            String message = chain.size() == 1
                    ? "module \"" + start + "\" contains an instance of itself (\"" + stackVia.get(at) + "\"), so it"
                    + " would be infinitely large. A module can only use other modules."
                    : "module \"" + start + "\" contains itself through other modules: " + path + ". A module cannot"
                    + " contain itself, directly or indirectly; break the chain.";
            recursion.computeIfAbsent(start, k -> new ArrayList<>()).add(Diagnostic.of(DiagnosticCode.NL015,
                    Location.element(start, stackVia.get(at)), message));
        }

        private void check(Module m) {
            List<Diagnostic> out = new ArrayList<>();
            ModuleSummary s = new ModuleChecker(m, name -> Optional.ofNullable(modules.get(name)),
                    name -> summaries.getOrDefault(name, ModuleSummary.NONE), typeNames, out).check();
            perModule.put(m, out);
            if (modules.get(m.name()) == m) {
                summaries.put(m.name(), s);
            }
        }
    }
}
