package com.darchan.lesson.check;

import com.darchan.diag.compare.Divergence;
import com.darchan.diag.compare.Lockstep;
import com.darchan.diag.compare.LockstepResult;
import com.darchan.diag.run.Debugger;
import com.darchan.lesson.Catalog;
import com.darchan.lesson.Check;
import com.darchan.lesson.FeedbackKind;
import com.darchan.lesson.InterfaceMismatch;
import com.darchan.lesson.Lesson;
import com.darchan.lesson.LessonInterface;
import com.darchan.lesson.LessonValidator;
import com.darchan.lesson.PartRules;
import com.darchan.lesson.ResolvedLesson;
import com.darchan.lesson.Value;
import com.darchan.netlist.Diagnostic;
import com.darchan.netlist.DiagnosticCode;
import com.darchan.netlist.Instance;
import com.darchan.netlist.Module;
import com.darchan.netlist.Names;
import com.darchan.netlist.Netlist;
import com.darchan.netlist.NetlistFormatException;
import com.darchan.netlist.NetlistReader;
import com.darchan.netlist.Port;
import com.darchan.netlist.Primitive;
import com.darchan.netlist.Severity;
import com.darchan.netlist.elaborate.Elaborator;
import com.darchan.netlist.elaborate.NetlistCircuit;
import com.darchan.netlist.validate.NetlistValidator;
import com.darchan.physical.probe.ClockedTarget;
import com.darchan.physical.sim.OscillationException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Checks a learner's netlist against a lesson and explains what is wrong ({@code docs/LESSON_FORMAT.md}, section 9).
 *
 * <p>The stages run in order and the check stops at the first one with an error:
 * <ol>
 *   <li><b>read</b> (when given text): the file is a netlist document;</li>
 *   <li><b>validate</b>: the netlist, with the lesson's provided modules added, has no validation errors (warnings and
 *       notes are carried along as notes); a module of the learner's that redefines a provided one is an error;</li>
 *   <li><b>interface</b>: the top module (named by the lesson) has exactly the lesson's ports;</li>
 *   <li><b>parts</b>: only allowed part types, no more than allowed, counted after flattening;</li>
 *   <li><b>elaborate</b>: the circuit is built on the gate-level simulator and settles;</li>
 *   <li><b>check</b>: the truth table, the test vectors, or the comparison with the reference, run in
 *       {@link Lockstep}.</li>
 * </ol>
 * The result is deterministic, also for seeded random stimulus.
 */
public final class LessonChecker {

    /** the root of the hierarchical names of the circuits a check builds */
    public static final String ROOT = "dut";

    private LessonChecker() {
    }

    /**
     * Checks {@code solution} against {@code lesson}.
     *
     * @throws com.darchan.lesson.InvalidLessonException if the lesson has authoring mistakes
     */
    public static CheckResult check(Lesson lesson, Netlist solution, Catalog catalog) {
        return check(LessonValidator.resolve(lesson, catalog), solution, CheckOptions.DEFAULT);
    }

    /** reads the solution document first; a file that is not a netlist fails at the read stage */
    public static CheckResult check(Lesson lesson, String solution, Catalog catalog) {
        return check(LessonValidator.resolve(lesson, catalog), solution, CheckOptions.DEFAULT);
    }

    public static CheckResult check(ResolvedLesson lesson, String solution, CheckOptions options) {
        Netlist netlist;
        try {
            netlist = NetlistReader.read(solution);
        } catch (NetlistFormatException e) {
            Run run = new Run(lesson, options);
            Diagnostic d = e.diagnostic();
            run.errors.add(run.item(FeedbackKind.INVALID_DOCUMENT, d.message(), Optional.of(d.code().name()),
                    Optional.of(d.location().toString()), List.of()));
            return run.finish(Stage.READ, "Your file could not be read as a circuit.");
        }
        return check(lesson, netlist, options);
    }

    public static CheckResult check(ResolvedLesson lesson, Netlist solution, CheckOptions options) {
        return new Run(lesson, options).run(solution);
    }

    /**
     * Runs the lesson's reference through the lesson's own check stage (not the parts rules, which the reference
     * need not follow): a lesson whose reference fails this is wrong.
     *
     * @throws IllegalArgumentException if the lesson has no reference
     */
    public static CheckResult selfCheck(Lesson lesson, Catalog catalog) {
        ResolvedLesson r = LessonValidator.resolve(lesson, catalog);
        Netlist reference = r.reference().orElseThrow(() -> new IllegalArgumentException("lesson " + lesson.id()
                + " has no reference"));
        Run run = new Run(r, CheckOptions.DEFAULT);
        return run.checkStage(new Bench(Elaborator.elaborate(reference, reference.top().orElseThrow(), ROOT),
                lesson.iface()));
    }

    /** one row of the waveform window */
    private record Row(int step, boolean tick, List<Value> inputs, List<Value> outputs, List<Value> expected) {
    }

    /** one planned step of a truth table or vectors check */
    private record Planned(List<Check.Assignment> set, boolean tick, List<Check.Assignment> expect) {
    }

    private static final class Run {
        final ResolvedLesson resolved;
        final Lesson lesson;
        final LessonInterface iface;
        final CheckOptions options;
        final List<Feedback> errors = new ArrayList<>();
        final List<Feedback> notes = new ArrayList<>();
        Optional<PartCount> parts = Optional.empty();
        Optional<CheckResult.Steps> steps = Optional.empty();

        Run(ResolvedLesson resolved, CheckOptions options) {
            this.resolved = resolved;
            this.lesson = resolved.lesson();
            this.iface = lesson.iface();
            this.options = options;
        }

        /** an error item without simulation data */
        Feedback item(FeedbackKind kind, String message, Optional<String> code, Optional<String> location,
                      List<String> ports) {
            return Feedback.of(kind, Severity.ERROR, message, Hints.resolve(lesson.hints(), kind, code, ports,
                    Hints.Context.NONE), code, location);
        }

        CheckResult finish(Stage stage, String message) {
            List<Feedback> all = new ArrayList<>(errors);
            all.addAll(notes);
            List<Feedback> kept = all.subList(0, Math.min(all.size(), options.maxItems()));
            return new CheckResult(lesson.id(), errors.isEmpty(), stage, message, steps, parts, kept,
                    all.size() - kept.size());
        }

        CheckResult run(Netlist solution) {
            // ---- validate
            Set<String> provided = resolved.library().modules().stream().map(Module::name)
                    .collect(Collectors.toSet());
            for (Module m : resolved.library().modules()) {
                Optional<Module> mine = solution.module(m.name());
                if (mine.isPresent() && !mine.get().equals(m)) {
                    errors.add(item(FeedbackKind.INVALID_NETLIST, "your design defines a module \"" + m.name()
                            + "\", but this lesson already provides one (from " + resolved.origins().get(m.name())
                            + "). Delete your definition or give it another name.",
                            Optional.of(DiagnosticCode.NL010.name()), Optional.of(m.name()), List.of()));
                }
            }
            if (!errors.isEmpty()) {
                return finish(Stage.VALIDATE, validateMessage());
            }
            Netlist merged = solution.withLibrary(resolved.library());
            boolean hasTop = solution.module(iface.module()).isPresent();
            for (Diagnostic d : NetlistValidator.validate(merged, hasTop ? iface.module() : null).diagnostics()) {
                if (d.location().module() != null && provided.contains(d.location().module())) {
                    continue; // inside a provided module: not the learner's business
                }
                boolean error = d.severity() == Severity.ERROR;
                Feedback f = Feedback.of(error ? FeedbackKind.INVALID_NETLIST : FeedbackKind.NETLIST_NOTE,
                        d.severity(), d.message(), Hints.resolve(lesson.hints(), error ? FeedbackKind.INVALID_NETLIST
                                : FeedbackKind.NETLIST_NOTE, Optional.of(d.code().name()), List.of(),
                                Hints.Context.NONE), Optional.of(d.code().name()),
                        Optional.of(d.location().toString()));
                (error ? errors : notes).add(f);
            }
            if (!errors.isEmpty()) {
                return finish(Stage.VALIDATE, validateMessage());
            }

            // ---- interface
            if (!hasTop) {
                List<String> mine = solution.modules().stream().map(Module::name).toList();
                String hint = Names.closest(iface.module(), mine).map(s -> " Did you mean \"" + s + "\"? Rename it to \""
                        + iface.module() + "\".").orElse(mine.isEmpty() ? " Your file has no modules."
                        : " Your modules: " + String.join(", ", mine) + ".");
                errors.add(item(FeedbackKind.WRONG_INTERFACE, "the lesson's circuit must be a module called \""
                        + iface.module() + "\", but your design has no such module." + hint, Optional.empty(),
                        Optional.empty(), List.of()));
                return finish(Stage.INTERFACE, interfaceMessage());
            }
            Module top = merged.module(iface.module()).orElseThrow();
            for (InterfaceMismatch mm : InterfaceMismatch.compare(iface, top)) {
                errors.add(item(FeedbackKind.WRONG_INTERFACE, interfaceText(mm, top), Optional.empty(),
                        Optional.of(iface.module() + "/" + mm.port()), List.of(mm.port())));
            }
            if (!errors.isEmpty()) {
                return finish(Stage.INTERFACE, interfaceMessage());
            }

            // ---- parts
            Parts counter = new Parts(merged, provided);
            PartCount count = counter.count(iface.module());
            parts = Optional.of(count);
            checkParts(merged, counter, count, provided);
            if (!errors.isEmpty()) {
                boolean disallowed = errors.stream().anyMatch(f -> f.kind() == FeedbackKind.DISALLOWED_PART);
                return finish(Stage.PARTS, disallowed ? "Your circuit uses parts this lesson does not allow."
                        : "Your circuit uses more parts than this lesson allows.");
            }

            // ---- elaborate
            Bench bench;
            try {
                bench = new Bench(Elaborator.elaborate(merged, iface.module(), ROOT), iface);
            } catch (OscillationException e) {
                errors.add(item(FeedbackKind.OSCILLATION, "your circuit never settles, even before the check drives"
                        + " its inputs: some signals keep changing.", Optional.empty(), Optional.empty(), List.of()));
                return finish(Stage.ELABORATE, "Your circuit never settles.");
            }
            return checkStage(bench);
        }

        String validateMessage() {
            return "Your circuit has " + errors.size() + (errors.size() == 1 ? " error that stops" : " errors that"
                    + " stop") + " it from being simulated.";
        }

        String interfaceMessage() {
            return "Your circuit does not have the interface this lesson asks for.";
        }

        String interfaceText(InterfaceMismatch mm, Module top) {
            return switch (mm.problem()) {
                case MISSING -> {
                    Port want = mm.expected().orElseThrow();
                    List<String> spare = top.ports().stream().filter(p -> iface.port(p.name()).isEmpty())
                            .map(Port::name).toList();
                    String hint = Names.closest(want.name(), spare).map(s -> " Is \"" + s + "\" meant to be \""
                            + want.name() + "\"?").orElse("");
                    yield "module " + iface.module() + " needs " + article(want) + " port \"" + want.name() + "\"" + bits(want)
                            + ", but it has none." + hint;
                }
                case EXTRA -> "port \"" + mm.port() + "\" of module " + iface.module() + " is not part of this"
                        + " lesson's interface; the ports are " + String.join(", ", iface.ports().stream()
                        .map(Port::name).toList()) + ".";
                case DIRECTION -> "port \"" + mm.port() + "\" of module " + iface.module() + " must be an "
                        + direction(mm.expected().orElseThrow()) + ", but yours is an "
                        + direction(mm.actual().orElseThrow()) + ".";
                case WIDTH -> "port \"" + mm.port() + "\" of module " + iface.module() + " must be "
                        + mm.expected().orElseThrow().width() + " bit" + (mm.expected().get().width() == 1 ? "" : "s")
                        + " wide, but yours is " + mm.actual().orElseThrow().width() + ".";
            };
        }

        static String article(Port p) {
            return p.direction() == com.darchan.netlist.Direction.IN ? "an input" : "an output";
        }

        static String direction(Port p) {
            return p.direction() == com.darchan.netlist.Direction.IN ? "input (\"dir\": \"in\")"
                    : "output (\"dir\": \"out\")";
        }

        static String bits(Port p) {
            return p.width() == 1 ? "" : " (" + p.width() + " bits)";
        }

        // ---- parts --------------------------------------------------------------------------------------------

        void checkParts(Netlist merged, Parts counter, PartCount count, Set<String> provided) {
            Optional<PartRules> rules = lesson.parts();
            for (String moduleName : count.byModule().keySet()) {
                for (Instance i : merged.module(moduleName).orElseThrow().instances()) {
                    if (!counter.isPart(i.type())) {
                        continue;
                    }
                    String what = "\"" + i.name() + "\" in " + moduleName + " is " + describe(i.type());
                    if (provided.contains(i.type()) && !resolved.unlocked().contains(i.type())) {
                        errors.add(item(FeedbackKind.DISALLOWED_PART, what + ", which is not available in this"
                                + " lesson.", Optional.empty(), Optional.of(moduleName + "/" + i.name()),
                                List.of()));
                    } else if (rules.isPresent() && !rules.get().allows(i.type())) {
                        errors.add(item(FeedbackKind.DISALLOWED_PART, what + ", which this lesson does not allow."
                                + " Allowed: " + allowed(rules.get()) + ".", Optional.empty(),
                                Optional.of(moduleName + "/" + i.name()), List.of()));
                    }
                }
            }
            if (rules.isEmpty() || !errors.isEmpty()) {
                return;
            }
            for (PartRules.Limit l : rules.get().allow()) {
                int used = count.count(l.type());
                if (l.max().isPresent() && used > l.max().get()) {
                    errors.add(item(FeedbackKind.TOO_MANY_PARTS, "your circuit uses " + quantity(l.type(), used)
                            + perModule(count, l.type()) + ", but this lesson allows at most " + l.max().get()
                            + ".", Optional.empty(), Optional.empty(), List.of()));
                }
            }
            Optional<Integer> maxTotal = rules.get().maxTotal();
            if (maxTotal.isPresent() && count.total() > maxTotal.get()) {
                errors.add(item(FeedbackKind.TOO_MANY_PARTS, "your circuit uses " + count.total() + " parts in total"
                        + ", but this lesson allows at most " + maxTotal.get() + ".", Optional.empty(),
                        Optional.empty(), List.of()));
            }
        }

        static String describe(String type) {
            return Primitive.byName(type).map(Primitive::withArticle).orElse("a " + type);
        }

        static String quantity(String type, int n) {
            String noun = Primitive.byName(type).map(Primitive::description).orElse(type);
            return n + " " + noun + (n == 1 ? "" : Primitive.byName(type).isPresent() ? "s" : " parts");
        }

        static String perModule(PartCount count, String type) {
            List<String> parts = new ArrayList<>();
            count.byModule().forEach((m, c) -> {
                if (c.containsKey(type)) {
                    parts.add(m + ": " + c.get(type));
                }
            });
            return " (" + String.join(", ", parts) + ")";
        }

        static String allowed(PartRules rules) {
            return String.join(", ", rules.allow().stream().map(l -> l.type() + l.max().map(m -> " (at most " + m
                    + ")").orElse("")).toList());
        }

        // ---- check stage --------------------------------------------------------------------------------------

        CheckResult checkStage(Bench dut) {
            return switch (lesson.check()) {
                case Check.TruthTable t -> runPlan(dut, truthTable(t), "row", "rows");
                case Check.Vectors v -> runPlan(dut, v.steps().stream().map(s -> new Planned(s.set(), s.tick(),
                        s.expect())).toList(), "step", "steps");
                case Check.Compare c -> compare(dut, c);
            };
        }

        Bench referenceBench() {
            Netlist ref = resolved.reference().orElseThrow();
            try {
                return new Bench(Elaborator.elaborate(ref, ref.top().orElseThrow(), ROOT), iface);
            } catch (OscillationException e) {
                throw referenceBroken("does not settle");
            }
        }

        IllegalStateException referenceBroken(String what) {
            return new IllegalStateException("the reference of lesson " + lesson.id() + " " + what);
        }

        List<Planned> truthTable(Check.TruthTable t) {
            List<Port> inputs = (t.inputs().isEmpty() ? iface.inputs().stream().map(Port::name).toList()
                    : t.inputs()).stream().map(n -> iface.port(n).orElseThrow()).toList();
            List<Port> outputs = (t.outputs().isEmpty() ? iface.outputs().stream().map(Port::name).toList()
                    : t.outputs()).stream().map(n -> iface.port(n).orElseThrow()).toList();
            List<Planned> plan = new ArrayList<>();
            if (t.exhaustive()) {
                Bench ref = referenceBench();
                for (List<Check.Assignment> set : Stimuli.exhaustive(inputs)) {
                    ref.set(set);
                    try {
                        ref.step(false);
                    } catch (OscillationException e) {
                        throw referenceBroken("does not settle for " + Hints.inputs(set));
                    }
                    plan.add(new Planned(set, false, outputs.stream().map(p -> new Check.Assignment(p.name(),
                            ref.read(p.name()))).toList()));
                }
                return plan;
            }
            for (List<Value> row : t.rows()) {
                List<Check.Assignment> set = new ArrayList<>();
                List<Check.Assignment> expect = new ArrayList<>();
                for (int c = 0; c < row.size(); c++) {
                    if (c < inputs.size()) {
                        set.add(new Check.Assignment(inputs.get(c).name(), row.get(c)));
                    } else {
                        expect.add(new Check.Assignment(outputs.get(c - inputs.size()).name(), row.get(c)));
                    }
                }
                plan.add(new Planned(set, false, expect));
            }
            return plan;
        }

        CheckResult runPlan(Bench dut, List<Planned> plan, String unit, String units) {
            Deque<Row> window = new ArrayDeque<>();
            int failed = 0;
            int run = 0;
            int first = 0;
            for (int i = 0; i < plan.size(); i++) {
                Planned s = plan.get(i);
                int number = i + 1;
                dut.set(s.set());
                run = number;
                try {
                    dut.step(s.tick());
                } catch (OscillationException e) {
                    failed++;
                    first = first == 0 ? number : first;
                    errors.add(oscillation(unit, number, inputs(dut.inputs()), window));
                    break;
                }
                List<Value> outputs = dut.outputs();
                List<Value> expected = new ArrayList<>();
                List<OutputCheck> checks = new ArrayList<>();
                for (int o = 0; o < iface.outputs().size(); o++) {
                    String port = iface.outputs().get(o).name();
                    Value actual = outputs.get(o);
                    Optional<Value> want = s.expect().stream().filter(a -> a.port().equals(port))
                            .map(Check.Assignment::value).findFirst();
                    expected.add(want.isPresent() ? want.get().expand(actual.length()) : new Value("-"));
                    want.ifPresent(v -> checks.add(OutputCheck.of(port, v, actual)));
                }
                push(window, new Row(number, s.tick(), dut.inputs(), outputs, expected));
                if (checks.stream().allMatch(OutputCheck::ok)) {
                    continue;
                }
                failed++;
                if (first == 0) {
                    first = number;
                }
                if (errors.size() < options.maxItems()) {
                    Optional<Integer> cycle = dut.clock == null ? Optional.empty() : Optional.of(dut.cycles());
                    errors.add(valueItem(unit, number, cycle, inputs(dut.inputs()), checks,
                            failed == 1 ? Optional.of(wave(window)) : Optional.empty()));
                }
            }
            steps = Optional.of(new CheckResult.Steps(unit, plan.size(), run, failed));
            if (failed == 0) {
                return finish(Stage.CHECK, "Passed: " + (plan.size() == 1 ? "the " + unit + " matches"
                        : "all " + plan.size() + " " + units + " match") + ".");
            }
            if (errors.get(0).kind() == FeedbackKind.OSCILLATION && failed == 1) {
                return finish(Stage.CHECK, "Your circuit did not settle at " + unit + " " + first + ".");
            }
            return finish(Stage.CHECK, failed + " of " + plan.size() + " " + units + (failed == 1 ? " is" : " are")
                    + " wrong; the first is " + unit + " " + first + ".");
        }

        void push(Deque<Row> window, Row row) {
            window.addLast(row);
            while (window.size() > options.waveSteps()) {
                window.removeFirst();
            }
        }

        List<Check.Assignment> inputs(List<Value> values) {
            List<Check.Assignment> out = new ArrayList<>();
            for (int i = 0; i < values.size(); i++) {
                out.add(new Check.Assignment(iface.inputs().get(i).name(), values.get(i)));
            }
            return out;
        }

        Waveform wave(Deque<Row> window) {
            List<Integer> numbers = new ArrayList<>();
            List<Boolean> ticks = new ArrayList<>();
            for (Row r : window) {
                numbers.add(r.step());
                ticks.add(r.tick());
            }
            List<Waveform.Signal> signals = new ArrayList<>();
            for (int i = 0; i < iface.inputs().size(); i++) {
                int k = i;
                signals.add(new Waveform.Signal(iface.inputs().get(i).name(), com.darchan.netlist.Direction.IN,
                        window.stream().map(r -> r.inputs().get(k)).toList(), List.of()));
            }
            for (int i = 0; i < iface.outputs().size(); i++) {
                int k = i;
                signals.add(new Waveform.Signal(iface.outputs().get(i).name(), com.darchan.netlist.Direction.OUT,
                        window.stream().map(r -> r.outputs().get(k)).toList(),
                        window.stream().map(r -> r.expected().get(k)).toList()));
            }
            return new Waveform(numbers, iface.clock().isPresent() ? ticks : List.of(), signals);
        }

        String where(String unit, int number, Optional<Integer> cycle, List<Check.Assignment> inputs) {
            String in = inputs.isEmpty() ? "" : Hints.inputs(inputs);
            if (cycle.isEmpty()) {
                return unit + " " + number + (in.isEmpty() ? "" : " (" + in + ")");
            }
            String clock = cycle.get() == 0 ? "before the first clock cycle" : "after clock cycle " + cycle.get();
            return unit + " " + number + " (" + clock + (in.isEmpty() ? "" : "; " + in) + ")";
        }

        Feedback valueItem(String unit, int number, Optional<Integer> cycle, List<Check.Assignment> inputs,
                           List<OutputCheck> checks, Optional<Waveform> wave) {
            List<OutputCheck> failing = checks.stream().filter(c -> !c.ok()).toList();
            boolean unknown = failing.stream().anyMatch(c -> c.status() == OutputCheck.Status.UNKNOWN);
            FeedbackKind kind = unknown ? FeedbackKind.UNKNOWN_VALUE : FeedbackKind.WRONG_VALUE;
            List<String> ports = new ArrayList<>();
            failing.stream().filter(c -> (c.status() == OutputCheck.Status.UNKNOWN) == unknown)
                    .forEach(c -> ports.add(c.port()));
            failing.stream().filter(c -> !ports.contains(c.port())).forEach(c -> ports.add(c.port()));
            String message = "At " + where(unit, number, cycle, inputs) + ", " + String.join("; ", failing.stream()
                    .map(c -> "output " + c.port() + " is " + c.actual() + " but " + c.expected() + " was expected")
                    .toList()) + ".";
            Optional<Integer> step = Optional.of(number);
            String hint = Hints.resolve(lesson.hints(), kind, Optional.empty(), ports, new Hints.Context(inputs,
                    checks, step, cycle));
            return new Feedback(kind, Severity.ERROR, message, hint, Optional.empty(), Optional.of(ports.get(0)), step,
                    cycle, inputs, checks, wave);
        }

        Feedback oscillation(String unit, int number, List<Check.Assignment> inputs, Deque<Row> window) {
            Optional<Integer> step = Optional.of(number);
            String hint = Hints.resolve(lesson.hints(), FeedbackKind.OSCILLATION, Optional.empty(), List.of(),
                    new Hints.Context(inputs, List.of(), step, Optional.empty()));
            return new Feedback(FeedbackKind.OSCILLATION, Severity.ERROR, "At " + where(unit, number, Optional.empty(),
                    inputs) + ", your circuit never settled: some signals kept changing.", hint, Optional.empty(),
                    Optional.empty(), step, Optional.empty(), inputs, List.of(),
                    window.isEmpty() ? Optional.empty() : Optional.of(wave(window)));
        }

        // ---- reference comparison in lockstep -----------------------------------------------------------------

        CheckResult compare(Bench dut, Check.Compare c) {
            List<List<Check.Assignment>> stimulus = switch (c.stimulus()) {
                case Check.Exhaustive e -> Stimuli.exhaustive(iface.inputs());
                case Check.Random r -> Stimuli.random(iface.inputs(), r.seed(), r.steps());
            };
            int total = stimulus.size();
            Bench ref = referenceBench();
            boolean clocked = iface.clock().isPresent();
            // outputs of both sides by step, recorded when the next step's stimulus is applied (the end of a step)
            TreeMap<Integer, List<Value>> refOutputs = new TreeMap<>();
            TreeMap<Integer, List<Value>> dutOutputs = new TreeMap<>();
            int[] calls = new int[2];
            ClockedTarget refTarget = ref.target(cycle -> {
                calls[0]++;
                record(refOutputs, (int) cycle, ref);
                ref.set(stimulus.get((int) cycle));
            });
            ClockedTarget dutTarget = dut.target(cycle -> {
                calls[1]++;
                record(dutOutputs, (int) cycle, dut);
                dut.set(stimulus.get((int) cycle));
            });
            Debugger refDebugger = new Debugger(refTarget, null);
            Debugger dutDebugger = new Debugger(dutTarget, null);
            try {
                refTarget.step();
            } catch (OscillationException e) {
                throw referenceBroken("does not settle at step 1");
            }
            int failedStep = 0;
            boolean oscillated = false;
            try {
                dutTarget.step();
            } catch (OscillationException e) {
                failedStep = 1;
                oscillated = true;
            }
            LockstepResult result = null;
            if (failedStep == 0) {
                result = Lockstep.builder("reference", refDebugger, "yours", dutDebugger)
                        .compareOnly(iface.outputs().stream().map(p -> dut.field(p.name())).toArray(String[]::new))
                        .build().run(total - 1);
                if (result.diverged()) {
                    Divergence d = result.divergence();
                    if (d.failureMessage().isPresent()) {
                        if (calls[0] > calls[1]) {
                            throw referenceBroken("does not settle at step " + calls[0]);
                        }
                        failedStep = calls[1];
                        oscillated = true;
                    } else {
                        failedStep = (int) d.step() + 1;
                    }
                }
            }
            if (failedStep == 0) {
                steps = Optional.of(new CheckResult.Steps("step", total, total, 0));
                return finish(Stage.CHECK, "Passed: your circuit matches the reference" + switch (c.stimulus()) {
                    case Check.Exhaustive e -> total == 1 ? "." : " for all " + total + " input combinations.";
                    case Check.Random r -> " for " + total + " random steps (seed " + r.seed() + ").";
                });
            }
            steps = Optional.of(new CheckResult.Steps("step", total, failedStep, 1));
            Deque<Row> window = new ArrayDeque<>();
            for (int s = Math.max(1, failedStep - options.waveSteps() + (oscillated ? 0 : 1)); s < failedStep; s++) {
                window.addLast(new Row(s, clocked, values(stimulus.get(s - 1)), dutOutputs.get(s), refOutputs.get(s)));
            }
            List<Check.Assignment> inputs = stimulus.get(failedStep - 1);
            if (oscillated) {
                errors.add(oscillation("step", failedStep, inputs, window));
                return finish(Stage.CHECK, "Your circuit did not settle at step " + failedStep + ".");
            }
            List<Value> expected = ref.outputs();
            List<Value> actual = dut.outputs();
            window.addLast(new Row(failedStep, clocked, values(inputs), actual, expected));
            List<OutputCheck> checks = new ArrayList<>();
            for (int o = 0; o < iface.outputs().size(); o++) {
                checks.add(OutputCheck.of(iface.outputs().get(o).name(), expected.get(o), actual.get(o)));
            }
            errors.add(valueItem("step", failedStep, clocked ? Optional.of(failedStep) : Optional.empty(), inputs,
                    checks, Optional.of(wave(window))));
            return finish(Stage.CHECK, "Your circuit differs from the reference at step " + failedStep + " of "
                    + total + " (the comparison stops at the first difference).");
        }

        void record(Map<Integer, List<Value>> outputs, int cycle, Bench bench) {
            if (cycle > 0) {
                outputs.put(cycle, bench.outputs());
                outputs.remove(cycle - options.waveSteps());
            }
        }

        static List<Value> values(List<Check.Assignment> assignments) {
            return assignments.stream().map(Check.Assignment::value).toList();
        }
    }
}
