package com.darchan.lesson;

import com.darchan.netlist.Diagnostic;
import com.darchan.netlist.DiagnosticCode;
import com.darchan.netlist.Direction;
import com.darchan.netlist.Instance;
import com.darchan.netlist.Module;
import com.darchan.netlist.Names;
import com.darchan.netlist.Netlist;
import com.darchan.netlist.NetlistFormatException;
import com.darchan.netlist.Port;
import com.darchan.netlist.Primitive;
import com.darchan.netlist.validate.NetlistValidator;

import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the mistakes a lesson author can make that the reader cannot see: columns and steps that name no port,
 * values of the wrong width, a reference that is missing, broken or does not match the interface, parts that do not
 * exist, earlier lessons that cannot be found, hints keyed by an unknown code or using an unknown placeholder, a
 * starter circuit that does not fit. Each problem is one line, {@code path: what is wrong}, the path being the JSON
 * path in the lesson document. A lesson with problems cannot check circuits.
 *
 * <p>Whether the reference actually passes the lesson's own check is a simulation, done by
 * {@code com.darchan.lesson.check.LessonChecker#selfCheck}.
 */
public final class LessonValidator {

    /** most input bits of an exhaustive check (2^16 steps) */
    public static final int MAX_EXHAUSTIVE_BITS = 16;

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z_]+)}");

    private LessonValidator() {
    }

    /** the problems found, empty if the lesson is usable */
    public static List<String> validate(Lesson lesson, Catalog catalog) {
        return new Run(lesson, catalog).run().problems;
    }

    /**
     * Validates the lesson and looks up what it refers to.
     *
     * @throws InvalidLessonException if the lesson has problems
     */
    public static ResolvedLesson resolve(Lesson lesson, Catalog catalog) {
        Run r = new Run(lesson, catalog).run();
        if (!r.problems.isEmpty()) {
            throw new InvalidLessonException(lesson.id(), r.problems);
        }
        return new ResolvedLesson(lesson, r.reference, new Netlist(new ArrayList<>(r.provided.values()), null),
                r.origins, r.unlocked);
    }

    /**
     * {@code name} and every module it uses, from {@code doc}, users after the modules they use.
     */
    static List<Module> withDependencies(Netlist doc, String name) {
        Map<String, Module> out = new LinkedHashMap<>();
        collect(doc, name, out, new HashSet<>());
        return new ArrayList<>(out.values());
    }

    private static void collect(Netlist doc, String name, Map<String, Module> out, Set<String> visiting) {
        Optional<Module> m = doc.module(name);
        if (m.isEmpty() || out.containsKey(name) || !visiting.add(name)) {
            return;
        }
        for (Instance i : m.get().instances()) {
            collect(doc, i.type(), out, visiting);
        }
        out.put(name, m.get());
    }

    private static final class Run {
        final Lesson lesson;
        final Catalog catalog;
        final LessonInterface iface;
        final List<String> problems = new ArrayList<>();
        final Map<String, Module> provided = new LinkedHashMap<>();
        final Map<String, String> origins = new LinkedHashMap<>();
        final Set<String> unlocked = new LinkedHashSet<>();
        Optional<Netlist> reference = Optional.empty();

        Run(Lesson lesson, Catalog catalog) {
            this.lesson = lesson;
            this.catalog = catalog;
            this.iface = lesson.iface();
        }

        Run run() {
            checkInterface();
            checkLibrary();
            checkParts();
            lesson.check().reference().ifPresent(r -> reference = resolveReference(r, "check.reference", iface,
                    "the reference"));
            checkCheck();
            checkHints();
            checkUnlocks();
            lesson.starter().ifPresent(this::checkStarter);
            return this;
        }

        void problem(String path, String message) {
            problems.add(path + ": " + message);
        }

        // ---- interface ----------------------------------------------------------------------------------------

        void checkInterface() {
            if (Primitive.byName(iface.module()).isPresent() || Names.isReserved(iface.module())) {
                problem("interface.module", "\"" + iface.module() + "\" cannot be a module name (it is a primitive"
                        + " or a reserved name).");
            }
            if (iface.ports().isEmpty()) {
                problem("interface.ports", "the interface has no ports.");
            }
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < iface.ports().size(); i++) {
                Port p = iface.ports().get(i);
                if (!seen.add(p.name())) {
                    problem("interface.ports[" + i + "]", "port \"" + p.name() + "\" is listed twice.");
                }
                if (Names.isReserved(p.name())) {
                    problem("interface.ports[" + i + "]", "\"" + p.name() + "\" cannot be a port name (X and Z are"
                            + " reserved).");
                }
            }
            if (!iface.ports().isEmpty() && iface.outputs().isEmpty()) {
                problem("interface.ports", "the interface has no output, so there is nothing to check.");
            }
            iface.clock().ifPresent(c -> {
                Optional<Port> p = iface.port(c);
                if (p.isEmpty() || p.get().direction() != Direction.IN || p.get().width() != 1) {
                    problem("interface.clock", "the clock \"" + c + "\" must be a 1-bit input port of the"
                            + " interface.");
                }
            });
        }

        // ---- library ------------------------------------------------------------------------------------------

        void checkLibrary() {
            for (Module m : lesson.library().modules()) {
                provide(m, "this lesson", "library.modules");
                unlocked.add(m.name());
            }
            List<String> ids = lesson.library().lessons();
            for (int i = 0; i < ids.size(); i++) {
                String id = ids.get(i);
                String path = "library.lessons[" + i + "]";
                if (id.equals(lesson.id())) {
                    problem(path, "a lesson cannot provide its own module.");
                    continue;
                }
                Optional<Lesson> earlier;
                try {
                    earlier = catalog.lesson(id);
                } catch (LessonFormatException | UncheckedIOException e) {
                    problem(path, "lesson " + id + " cannot be read: " + e.getMessage());
                    continue;
                }
                if (earlier.isEmpty()) {
                    problem(path, "there is no lesson \"" + id + "\".");
                    continue;
                }
                Lesson l = earlier.get();
                Optional<Reference> ref = l.check().reference();
                if (l.unlocks().isEmpty() || ref.isEmpty()) {
                    problem(path, "lesson " + id + " unlocks nothing (it needs \"unlocks\" and a check with a"
                            + " reference that implements what it unlocks).");
                    continue;
                }
                Optional<Netlist> doc = resolveReference(ref.get(), path, l.iface(), "the reference of lesson " + id);
                if (doc.isEmpty()) {
                    continue;
                }
                for (String name : l.unlocks()) {
                    if (doc.get().module(name).isEmpty()) {
                        problem(path, "the reference of lesson " + id + " has no module \"" + name + "\", which the"
                                + " lesson unlocks.");
                        continue;
                    }
                    for (Module m : withDependencies(doc.get(), name)) {
                        provide(m, "lesson " + id, path);
                    }
                    unlocked.add(name);
                }
            }
            if (!provided.isEmpty()) {
                for (Diagnostic d : NetlistValidator.validate(new Netlist(new ArrayList<>(provided.values()), null))
                        .errors()) {
                    problem("library", "the provided modules have an error: " + d);
                }
            }
            if (provided.containsKey(iface.module())) {
                problem("interface.module", "\"" + iface.module() + "\" is the name of a provided module ("
                        + origins.get(iface.module()) + "); the learner's module needs its own name.");
            }
        }

        void provide(Module m, String origin, String path) {
            Module existing = provided.get(m.name());
            if (existing == null) {
                provided.put(m.name(), m);
                origins.put(m.name(), origin);
            } else if (!existing.equals(m)) {
                problem(path, "module \"" + m.name() + "\" from " + origin + " differs from the one from "
                        + origins.get(m.name()) + ".");
            }
        }

        // ---- parts --------------------------------------------------------------------------------------------

        void checkParts() {
            if (lesson.parts().isEmpty()) {
                return;
            }
            List<PartRules.Limit> allow = lesson.parts().get().allow();
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < allow.size(); i++) {
                String type = allow.get(i).type();
                String path = "parts.allow[" + i + "]";
                if (!seen.add(type)) {
                    problem(path, "part type " + type + " is listed twice.");
                } else if (Primitive.byName(type).isEmpty() && !unlocked.contains(type)) {
                    problem(path + ".type", "\"" + type + "\" is neither a primitive nor a module this lesson provides"
                            + (unlocked.isEmpty() ? "." : " (provided: " + String.join(", ", unlocked) + ")."));
                }
            }
        }

        // ---- references ---------------------------------------------------------------------------------------

        Optional<Netlist> resolveReference(Reference ref, String path, LessonInterface target, String what) {
            Netlist doc;
            switch (ref) {
                case Reference.Inline i -> doc = i.netlist();
                case Reference.FromLibrary l -> {
                    Optional<Netlist> found;
                    try {
                        found = catalog.library(l.library());
                    } catch (NetlistFormatException | UncheckedIOException e) {
                        problem(path, what + ": library " + l.library() + " cannot be read: " + e.getMessage());
                        return Optional.empty();
                    }
                    if (found.isEmpty()) {
                        problem(path, what + ": there is no netlist library \"" + l.library() + "\".");
                        return Optional.empty();
                    }
                    doc = found.get();
                }
            }
            String module = ref.moduleOr(target.module());
            Optional<Module> m = doc.module(module);
            if (m.isEmpty()) {
                problem(path, what + " has no module \"" + module + "\" (modules: " + String.join(", ",
                        doc.modules().stream().map(Module::name).toList()) + ").");
                return Optional.empty();
            }
            List<Diagnostic> errors = NetlistValidator.validate(doc, module).errors();
            for (Diagnostic d : errors) {
                problem(path, what + " has an error: " + d);
            }
            List<InterfaceMismatch> mismatches = InterfaceMismatch.compare(target, m.get());
            if (!mismatches.isEmpty()) {
                problem(path, what + " (module " + module + ") does not match the interface: " + String.join("; ",
                        mismatches.stream().map(InterfaceMismatch::toString).toList()) + ".");
            }
            return errors.isEmpty() && mismatches.isEmpty() ? Optional.of(doc.withTop(module)) : Optional.empty();
        }

        // ---- check --------------------------------------------------------------------------------------------

        void checkCheck() {
            switch (lesson.check()) {
                case Check.TruthTable t -> checkTruthTable(t);
                case Check.Vectors v -> checkVectors(v);
                case Check.Compare c -> {
                    if (c.stimulus() instanceof Check.Exhaustive) {
                        checkExhaustiveSize("check.stimulus");
                    }
                }
            }
        }

        void checkExhaustiveSize(String path) {
            int bits = iface.inputs().stream().mapToInt(Port::width).sum();
            if (bits > MAX_EXHAUSTIVE_BITS) {
                problem(path, "exhaustive inputs need 2^" + bits + " steps; at most " + MAX_EXHAUSTIVE_BITS
                        + " input bits can be tried exhaustively (use a seeded random stimulus).");
            }
        }

        void checkTruthTable(Check.TruthTable t) {
            if (iface.clock().isPresent()) {
                problem("check.kind", "a truth table checks a combinational circuit, but this lesson has a clock; use"
                        + " a vectors check.");
            }
            List<String> inputs = t.inputs().isEmpty() ? iface.inputs().stream().map(Port::name).toList()
                    : t.inputs();
            List<String> outputs = t.outputs().isEmpty() ? iface.outputs().stream().map(Port::name).toList()
                    : t.outputs();
            columns(inputs, Direction.IN, "check.inputs", "an input");
            columns(outputs, Direction.OUT, "check.outputs", "an output");
            for (Port p : iface.inputs()) {
                if (!inputs.contains(p.name())) {
                    problem("check.inputs", "input " + p.name() + " has no column; every row must set every input.");
                }
            }
            if (t.exhaustive()) {
                if (t.reference().isEmpty()) {
                    problem("check.rows", "\"exhaustive\" rows are computed by the reference, but the check has"
                            + " none.");
                }
                checkExhaustiveSize("check.rows");
                return;
            }
            List<String> columns = new ArrayList<>(inputs);
            columns.addAll(outputs);
            for (int r = 0; r < t.rows().size(); r++) {
                List<Value> row = t.rows().get(r);
                if (row.size() != columns.size()) {
                    problem("check.rows[" + r + "]", "the row has " + row.size() + " values but there are "
                            + columns.size() + " columns (" + String.join(", ", columns) + ").");
                    continue;
                }
                for (int c = 0; c < row.size(); c++) {
                    value(columns.get(c), row.get(c), c < inputs.size(), "check.rows[" + r + "][" + c + "]");
                }
            }
        }

        void columns(List<String> names, Direction dir, String path, String what) {
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < names.size(); i++) {
                String n = names.get(i);
                if (!seen.add(n)) {
                    problem(path + "[" + i + "]", n + " is listed twice.");
                } else if (!isPort(n, dir)) {
                    problem(path + "[" + i + "]", n + " is not " + what + " of the interface.");
                }
            }
        }

        boolean isPort(String name, Direction dir) {
            return (dir == Direction.IN ? iface.inputs() : iface.outputs()).stream()
                    .anyMatch(p -> p.name().equals(name));
        }

        /** a value for port {@code port}, already known to be an input or output of the interface */
        void value(String port, Value v, boolean input, String path) {
            Optional<Port> p = iface.port(port);
            if (p.isEmpty()) {
                return; // reported with the column
            }
            int width = p.get().width();
            if (!v.fits(width)) {
                problem(path, "\"" + v + "\" has " + v.length() + " digits but " + port + " is " + width
                        + " bits wide; give " + width + " digits, or one digit for all bits.");
            }
            if (input && v.hasDontCare()) {
                problem(path, "an input cannot be \"-\" (don't care): the checker must drive it with 0, 1, X or Z.");
            }
        }

        void checkVectors(Check.Vectors v) {
            Set<String> driven = new HashSet<>();
            for (int i = 0; i < v.steps().size(); i++) {
                Check.Step s = v.steps().get(i);
                String path = "check.steps[" + i + "]";
                if (s.tick() && iface.clock().isEmpty()) {
                    problem(path + ".tick", "the step ticks the clock, but the interface names no clock.");
                }
                for (Check.Assignment a : s.set()) {
                    if (iface.clock().equals(Optional.of(a.port()))) {
                        problem(path + ".set." + a.port(), "the clock is driven by \"tick\", not set.");
                    } else if (!isPort(a.port(), Direction.IN)) {
                        problem(path + ".set." + a.port(), a.port() + " is not an input of the interface.");
                    } else {
                        value(a.port(), a.value(), true, path + ".set." + a.port());
                        driven.add(a.port());
                    }
                }
                for (Check.Assignment a : s.expect()) {
                    if (!isPort(a.port(), Direction.OUT)) {
                        problem(path + ".expect." + a.port(), a.port() + " is not an output of the interface.");
                    } else {
                        value(a.port(), a.value(), false, path + ".expect." + a.port());
                    }
                }
                if (i == 0) {
                    for (Port p : iface.inputs()) {
                        if (!driven.contains(p.name())) {
                            problem(path + ".set", "the first step must set every input; " + p.name()
                                    + " is not set.");
                        }
                    }
                }
            }
        }

        // ---- hints, unlocks, starter --------------------------------------------------------------------------

        void checkHints() {
            for (int i = 0; i < lesson.hints().size(); i++) {
                Hint h = lesson.hints().get(i);
                String path = "hints[" + i + "]";
                h.port().ifPresent(p -> {
                    if (iface.port(p).isEmpty()) {
                        problem(path + ".port", "\"" + p + "\" is not a port of the interface.");
                    }
                });
                h.code().ifPresent(c -> {
                    try {
                        DiagnosticCode.valueOf(c);
                    } catch (IllegalArgumentException e) {
                        problem(path + ".code", "there is no netlist diagnostic code " + c + ".");
                    }
                });
                Matcher m = PLACEHOLDER.matcher(h.text());
                while (m.find()) {
                    if (!Hint.PLACEHOLDERS.contains(m.group(1))) {
                        problem(path + ".text", "unknown placeholder {" + m.group(1) + "}; the placeholders are "
                                + String.join(", ", Hint.PLACEHOLDERS.stream().map(s -> "{" + s + "}").toList())
                                + ".");
                    }
                }
            }
        }

        void checkUnlocks() {
            for (int i = 0; i < lesson.unlocks().size(); i++) {
                if (!lesson.unlocks().get(i).equals(iface.module())) {
                    problem("unlocks[" + i + "]", "a lesson can only unlock its own module, \"" + iface.module()
                            + "\".");
                }
            }
            Optional<Reference> ref = lesson.check().reference();
            if (!lesson.unlocks().isEmpty() && (ref.isEmpty() || !ref.get().moduleOr(iface.module())
                    .equals(iface.module()))) {
                problem("unlocks", "what a lesson unlocks is implemented by its reference, so the check needs a"
                        + " reference whose module is called \"" + iface.module() + "\".");
            }
        }

        void checkStarter(Netlist starter) {
            Netlist merged;
            try {
                merged = starter.withLibrary(new Netlist(new ArrayList<>(provided.values()), null));
            } catch (IllegalArgumentException e) {
                problem("starter", e.getMessage() + ".");
                return;
            }
            Optional<Module> m = merged.module(iface.module());
            if (m.isEmpty()) {
                problem("starter", "the starter circuit has no module \"" + iface.module() + "\".");
                return;
            }
            for (Diagnostic d : NetlistValidator.validate(merged, iface.module()).errors()) {
                problem("starter", "the starter circuit has an error: " + d);
            }
            for (InterfaceMismatch mm : InterfaceMismatch.compare(iface, m.get())) {
                problem("starter", "the starter circuit does not match the interface: " + mm + ".");
            }
        }
    }
}
