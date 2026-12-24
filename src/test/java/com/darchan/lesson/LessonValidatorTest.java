package com.darchan.lesson;

import com.darchan.netlist.Module;
import com.darchan.netlist.Netlist;
import com.darchan.netlist.NetlistFormatException;
import com.darchan.netlist.NetlistReader;
import org.junit.jupiter.api.Test;

import java.io.UncheckedIOException;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.darchan.lesson.TestLessons.*;
import static org.junit.jupiter.api.Assertions.*;

class LessonValidatorTest {

    static final Catalog NONE = Catalog.of(Map.of(), Map.of());

    static final String NOT_REF = inlineRef(netlist(notModule("m")));

    /** a NOT lesson unlocking {@code m}, to be provided by later lessons */
    static Lesson earlier(String id, String module, String... extra) {
        String iface = IFACE.replace("\"module\": \"m\"", "\"module\": \"" + module + "\"");
        String check = "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\", \"1\"]], "
                + inlineRef(netlist(notModule(module))) + "}";
        String[] members = new String[2 + extra.length + 1];
        members[0] = iface;
        members[1] = check;
        System.arraycopy(extra, 0, members, 2, extra.length);
        members[members.length - 1] = "\"unlocks\": [\"" + module + "\"]";
        return LessonReader.read(lesson(members).replace("\"id\": \"t\"", "\"id\": \"" + id + "\""));
    }

    static Lesson withCheck(Lesson e, Check check) {
        return new Lesson(1, e.id(), e.title(), 1, e.meta(), e.goal(), e.iface(), e.parts(), e.starter(),
                e.library(), check, e.hints(), e.unlocks());
    }

    static List<String> problems(Catalog catalog, String... members) {
        return LessonValidator.validate(read(members), catalog);
    }

    static void assertProblem(String expected, List<String> problems) {
        assertTrue(problems.contains(expected), () -> "expected\n  " + expected + "\nin\n  "
                + String.join("\n  ", problems));
    }

    static void assertProblemStarting(String expected, List<String> problems) {
        assertTrue(problems.stream().anyMatch(p -> p.startsWith(expected)), () -> "expected\n  " + expected
                + "...\nin\n  " + String.join("\n  ", problems));
    }

    @Test
    void aGoodLessonHasNoProblemsAndResolves() {
        Lesson l = read(IFACE, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\", \"1\"]], " + NOT_REF + "}",
                "\"unlocks\": [\"m\"]");
        assertEquals(List.of(), LessonValidator.validate(l, NONE));
        ResolvedLesson r = LessonValidator.resolve(l, NONE);
        assertEquals(Optional.of("m"), r.reference().orElseThrow().top());
        assertEquals(List.of(), r.library().modules());
        assertEquals(Set.of(), r.unlocked());
    }

    @Test
    void resolveRejectsALessonWithProblems() {
        Lesson l = read(IFACE.replace("\"y\", \"dir\": \"out\"", "\"y\", \"dir\": \"in\""), NOT_ROWS);
        InvalidLessonException e = assertThrows(InvalidLessonException.class, () -> LessonValidator.resolve(l, NONE));
        assertEquals("lesson t has 1 problem:\n  interface.ports: the interface has no output, so there is nothing"
                + " to check.", e.getMessage());
        assertEquals(1, e.problems().size());
        assertEquals("lesson x has 2 problems:\n  p: m\n  q: n", new InvalidLessonException("x", List.of("p: m",
                "q: n")).getMessage());
        assertEquals("lesson x has 1 problem:\n  p: m", new InvalidLessonException("x", List.of("p: m")).getMessage());
    }

    @Test
    void interfaceProblems() {
        assertProblem("interface.module: \"NAND\" cannot be a module name (it is a primitive or a reserved name).",
                problems(NONE, IFACE.replace("\"module\": \"m\"", "\"module\": \"NAND\""), NOT_ROWS));
        assertProblem("interface.module: \"X\" cannot be a module name (it is a primitive or a reserved name).",
                problems(NONE, IFACE.replace("\"module\": \"m\"", "\"module\": \"X\""), NOT_ROWS));
        List<String> empty = problems(NONE, "\"interface\": {\"module\": \"m\", \"ports\": []}",
                "\"check\": {\"kind\": \"vectors\", \"steps\": [{}]}");
        assertEquals(List.of("interface.ports: the interface has no ports."), empty);
        String twice = "\"interface\": {\"module\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\"},"
                + " {\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"Z\", \"dir\": \"out\"}]}";
        List<String> p = problems(NONE, twice, "\"check\": {\"kind\": \"vectors\", \"steps\": [{\"set\": {\"a\": \"1\"}}]}");
        assertProblem("interface.ports[1]: port \"a\" is listed twice.", p);
        assertProblem("interface.ports[2]: \"Z\" cannot be a port name (X and Z are reserved).", p);
        String clocked = "\"interface\": {\"module\": \"m\", \"clock\": \"%s\", \"ports\": [{\"name\": \"a\","
                + " \"dir\": \"in\", \"width\": 2}, {\"name\": \"y\", \"dir\": \"out\"}]}";
        String vectors = "\"check\": {\"kind\": \"vectors\", \"steps\": [{\"set\": {\"a\": \"0\"}}]}";
        for (String clock : List.of("y", "a", "nope")) {
            assertProblem("interface.clock: the clock \"" + clock + "\" must be a 1-bit input port of the interface.",
                    problems(NONE, clocked.formatted(clock), vectors.replace("\"a\": \"0\"", "\"a\": \"0\"")));
        }
    }

    @Test
    void libraryProblems() {
        Lesson inv = earlier("inv", "inv");
        Catalog catalog = Catalog.of(Map.of("inv", inv, "t", inv, "nothing", read(IFACE, NOT_ROWS),
                "bad-ref", withCheck(earlier("bad-ref", "inv2"), new Check.TruthTable(List.of(), List.of(),
                        List.of(List.of(Value.parse("0"), Value.parse("1"))), false, Optional.of(
                        new Reference.FromLibrary("missing", Optional.empty()))))), Map.of());
        assertProblem("library.lessons[0]: a lesson cannot provide its own module.",
                problems(catalog, IFACE, NOT_ROWS, "\"library\": {\"lessons\": [\"t\"]}"));
        assertProblem("library.lessons[0]: there is no lesson \"ghost\".",
                problems(catalog, IFACE, NOT_ROWS, "\"library\": {\"lessons\": [\"ghost\"]}"));
        assertProblem("library.lessons[0]: lesson nothing unlocks nothing (it needs \"unlocks\" and a check with a"
                + " reference that implements what it unlocks).",
                problems(catalog, IFACE, NOT_ROWS, "\"library\": {\"lessons\": [\"nothing\"]}"));
        assertProblem("library.lessons[0]: the reference of lesson bad-ref: there is no netlist library \"missing\".",
                problems(catalog, IFACE, NOT_ROWS, "\"library\": {\"lessons\": [\"bad-ref\"]}"));
        assertProblem("interface.module: \"inv\" is the name of a provided module (lesson inv); the learner's module"
                + " needs its own name.", problems(catalog, IFACE.replace("\"module\": \"m\"", "\"module\": \"inv\""),
                NOT_ROWS, "\"library\": {\"lessons\": [\"inv\"]}"));
        // the same module from two places must be the same
        String other = "\"library\": {\"lessons\": [\"inv\"], \"modules\": [" + module("inv", "a:in,y:out",
                inst("g", "BUF", "in=a,out=y")) + "]}";
        assertProblem("library.lessons[0]: module \"inv\" from lesson inv differs from the one from this lesson.",
                problems(catalog, IFACE, NOT_ROWS, other));
        String same = "\"library\": {\"lessons\": [\"inv\"], \"modules\": [" + notModule("inv") + "]}";
        assertEquals(List.of(), problems(catalog, IFACE, NOT_ROWS, same));
        String broken = "\"library\": {\"modules\": [" + module("bad", "a:in,y:out", inst("g", "FROB", "in=a,out=y"))
                + "]}";
        assertProblemStarting("library: the provided modules have an error: ",
                problems(catalog, IFACE, NOT_ROWS, broken));
    }

    @Test
    void anEarlierLessonMustUnlockAModuleItsReferenceHas() {
        Lesson e = earlier("wrong", "inv");
        Lesson wrong = new Lesson(1, e.id(), e.title(), 1, e.meta(), e.goal(), e.iface(), e.parts(), e.starter(),
                e.library(), e.check(), e.hints(), List.of("other"));
        Catalog catalog = Catalog.of(Map.of("wrong", wrong), Map.of());
        assertProblem("library.lessons[0]: the reference of lesson wrong has no module \"other\", which the lesson"
                + " unlocks.", problems(catalog, IFACE, NOT_ROWS, "\"library\": {\"lessons\": [\"wrong\"]}"));
    }

    @Test
    void unreadableCatalogEntriesAreProblems() {
        Catalog broken = new Catalog() {
            @Override
            public Optional<Lesson> lesson(String id) {
                if (id.equals("io")) {
                    throw new UncheckedIOException("disk", new IOException("gone"));
                }
                throw new LessonFormatException("id", "bad id");
            }

            @Override
            public Optional<Netlist> library(String id) {
                throw new NetlistFormatException(com.darchan.netlist.DiagnosticCode.NL002, com.darchan.netlist.Location.document(), "broken");
            }
        };
        assertProblem("library.lessons[0]: lesson x cannot be read: id: bad id",
                problems(broken, IFACE, NOT_ROWS, "\"library\": {\"lessons\": [\"x\"]}"));
        assertProblem("library.lessons[0]: lesson io cannot be read: disk",
                problems(broken, IFACE, NOT_ROWS, "\"library\": {\"lessons\": [\"io\"]}"));
        assertProblemStarting("check.reference: the reference: library arith cannot be read: ",
                problems(broken, IFACE, "\"check\": {\"kind\": \"reference\", \"stimulus\": \"exhaustive\","
                        + " \"reference\": {\"library\": \"arith\"}}"));
    }

    @Test
    void partProblems() {
        List<String> p = problems(NONE, IFACE, NOT_ROWS, "\"parts\": {\"allow\": [{\"type\": \"NAND\"}, {\"type\":"
                + " \"NAND\"}, {\"type\": \"inv\"}]}");
        assertProblem("parts.allow[1]: part type NAND is listed twice.", p);
        assertProblem("parts.allow[2].type: \"inv\" is neither a primitive nor a module this lesson provides.", p);
        p = problems(NONE, IFACE, NOT_ROWS, "\"parts\": {\"allow\": [{\"type\": \"buf2\"}]}",
                "\"library\": {\"modules\": [" + notModule("inv") + "]}");
        assertProblem("parts.allow[0].type: \"buf2\" is neither a primitive nor a module this lesson provides"
                + " (provided: inv).", p);
    }

    @Test
    void referenceProblems() {
        Catalog libs = Catalog.of(Map.of(), Map.of("lib", NetlistReader.read(netlist(notModule("m"),
                notModule("n")))));
        String compare = "\"check\": {\"kind\": \"reference\", \"stimulus\": \"exhaustive\", \"reference\": %s}";
        assertEquals(List.of(), problems(libs, IFACE, compare.formatted("{\"library\": \"lib\"}")));
        assertEquals(List.of(), problems(libs, IFACE, compare.formatted("{\"library\": \"lib\", \"module\": \"n\"}")));
        assertProblem("check.reference: the reference: there is no netlist library \"nope\".",
                problems(libs, IFACE, compare.formatted("{\"library\": \"nope\"}")));
        assertProblem("check.reference: the reference has no module \"q\" (modules: m, n).",
                problems(libs, IFACE, compare.formatted("{\"library\": \"lib\", \"module\": \"q\"}")));
        String broken = netlist(module("m", "a:in,y:out", inst("g", "NOT", "in=a,out=nowhere")));
        assertProblemStarting("check.reference: the reference has an error: ",
                problems(libs, IFACE, compare.formatted("{\"netlist\": " + broken + "}")));
        String wide = netlist(module("m", "a:in,y:out:2,extra:out", inst("g", "NOT", "in=a,out=extra")));
        assertProblemStarting("check.reference: the reference (module m) does not match the interface: port y is 2"
                + " bits wide, not 1; extra port extra.", problems(libs, IFACE, compare.formatted("{\"netlist\": "
                + wide + "}")));
    }

    @Test
    void anExhaustiveStimulusHasAtMost16InputBits() {
        String iface = "\"interface\": {\"module\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\", \"width\":"
                + " 9}, {\"name\": \"b\", \"dir\": \"in\", \"width\": 8}, {\"name\": \"y\", \"dir\": \"out\"}]}";
        String message = "exhaustive inputs need 2^17 steps; at most 16 input bits can be tried exhaustively (use a"
                + " seeded random stimulus).";
        Catalog libs = Catalog.of(Map.of(), Map.of("lib", NetlistReader.read(netlist(module("m",
                "a:in:9,b:in:8,y:out", inst("g", "CONST", "out=y").replace("}}", "}, \"params\": {\"value\":"
                        + " \"1\"}}"))))));
        assertProblem("check.stimulus: " + message, problems(libs, iface, "\"check\": {\"kind\": \"reference\","
                + " \"stimulus\": \"exhaustive\", \"reference\": {\"library\": \"lib\"}}"));
        assertProblem("check.rows: " + message, problems(libs, iface, "\"check\": {\"kind\": \"truth_table\","
                + " \"rows\": \"exhaustive\", \"reference\": {\"library\": \"lib\"}}"));
        assertEquals(List.of(), problems(libs, iface, "\"check\": {\"kind\": \"reference\", \"stimulus\": {\"seed\":"
                + " 1, \"steps\": 5}, \"reference\": {\"library\": \"lib\"}}"));
    }

    @Test
    void truthTableProblems() {
        String clocked = "\"interface\": {\"module\": \"m\", \"clock\": \"c\", \"ports\": [{\"name\": \"c\", \"dir\":"
                + " \"in\"}, {\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"y\", \"dir\": \"out\"}]}";
        assertProblem("check.kind: a truth table checks a combinational circuit, but this lesson has a clock; use a"
                + " vectors check.", problems(NONE, clocked, NOT_ROWS));
        List<String> p = problems(NONE, IFACE, "\"check\": {\"kind\": \"truth_table\", \"inputs\": [\"y\", \"y\"],"
                + " \"outputs\": [\"a\"], \"rows\": [[\"0\", \"1\", \"0\"]]}");
        assertProblem("check.inputs[0]: y is not an input of the interface.", p);
        assertProblem("check.inputs[1]: y is listed twice.", p);
        assertProblem("check.outputs[0]: a is not an output of the interface.", p);
        assertProblem("check.inputs: input a has no column; every row must set every input.", p);
        assertProblem("check.rows: \"exhaustive\" rows are computed by the reference, but the check has none.",
                problems(NONE, IFACE, "\"check\": {\"kind\": \"truth_table\", \"rows\": \"exhaustive\"}"));
        p = problems(NONE, IFACE, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\"], [\"-\", \"0b11\"],"
                + " [\"0b1\", \"X\"]]}");
        assertProblem("check.rows[0]: the row has 1 values but there are 2 columns (a, y).", p);
        assertProblem("check.rows[1][0]: an input cannot be \"-\" (don't care): the checker must drive it with 0, 1,"
                + " X or Z.", p);
        assertProblem("check.rows[1][1]: \"0b11\" has 2 digits but y is 1 bits wide; give 1 digits, or one digit for"
                + " all bits.", p);
        assertEquals(3, p.size());
        assertEquals(List.of("check.outputs[0]: q is not an output of the interface."), problems(NONE, IFACE,
                "\"check\": {\"kind\": \"truth_table\", \"inputs\": [\"a\"], \"outputs\": [\"q\"], \"rows\":"
                        + " [[\"0\", \"0\"]]}"));
    }

    @Test
    void vectorProblems() {
        List<String> p = problems(NONE, IFACE, "\"check\": {\"kind\": \"vectors\", \"steps\": [{\"set\": {\"y\":"
                + " \"0\"}, \"tick\": true, \"expect\": {\"a\": \"1\", \"y\": \"0b10\"}}, {\"set\": {\"a\": \"-\"}}]}");
        assertProblem("check.steps[0].tick: the step ticks the clock, but the interface names no clock.", p);
        assertProblem("check.steps[0].set.y: y is not an input of the interface.", p);
        assertProblem("check.steps[0].expect.a: a is not an output of the interface.", p);
        assertProblem("check.steps[0].expect.y: \"0b10\" has 2 digits but y is 1 bits wide; give 1 digits, or one"
                + " digit for all bits.", p);
        assertProblem("check.steps[0].set: the first step must set every input; a is not set.", p);
        assertProblem("check.steps[1].set.a: an input cannot be \"-\" (don't care): the checker must drive it with"
                + " 0, 1, X or Z.", p);
        String clocked = "\"interface\": {\"module\": \"m\", \"clock\": \"c\", \"ports\": [{\"name\": \"c\", \"dir\":"
                + " \"in\"}, {\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"y\", \"dir\": \"out\"}]}";
        p = problems(NONE, clocked, "\"check\": {\"kind\": \"vectors\", \"steps\": [{\"set\": {\"a\": \"0\", \"c\":"
                + " \"1\"}, \"tick\": true}]}");
        assertEquals(List.of("check.steps[0].set.c: the clock is driven by \"tick\", not set."), p);
    }

    @Test
    void hintProblems() {
        List<String> p = problems(NONE, IFACE, NOT_ROWS, "\"hints\": [{\"port\": \"q\", \"text\": \"t\"}, {\"code\":"
                + " \"NL999\", \"text\": \"t\"}, {\"kind\": \"wrong_value\", \"text\": \"{port} {when} {actual}\"}]");
        assertEquals(List.of("hints[0].port: \"q\" is not a port of the interface.",
                "hints[1].code: there is no netlist diagnostic code NL999.",
                "hints[2].text: unknown placeholder {when}; the placeholders are {port}, {expected}, {actual},"
                        + " {inputs}, {cycle}, {step}."), p);
    }

    @Test
    void unlockProblems() {
        assertEquals(List.of("unlocks[0]: a lesson can only unlock its own module, \"m\".",
                "unlocks: what a lesson unlocks is implemented by its reference, so the check needs a reference whose"
                        + " module is called \"m\"."), problems(NONE, IFACE, NOT_ROWS, "\"unlocks\": [\"q\"]"));
        Catalog libs = Catalog.of(Map.of(), Map.of("lib", NetlistReader.read(netlist(notModule("n")))));
        assertEquals(List.of("unlocks: what a lesson unlocks is implemented by its reference, so the check needs a"
                + " reference whose module is called \"m\"."), problems(libs, IFACE, "\"check\": {\"kind\":"
                + " \"reference\", \"stimulus\": \"exhaustive\", \"reference\": {\"library\": \"lib\", \"module\":"
                + " \"n\"}}", "\"unlocks\": [\"m\"]"));
    }

    @Test
    void starterProblems() {
        String lib = "\"library\": {\"modules\": [" + notModule("inv") + "]}";
        assertEquals(List.of(), problems(NONE, IFACE, NOT_ROWS, lib, "\"starter\": " + netlist(module("m",
                "a:in,y:out", inst("i", "inv", "a=a,y=y")))));
        assertProblemStarting("starter: ", problems(NONE, IFACE, NOT_ROWS, lib, "\"starter\": " + netlist(
                module("inv", "a:in,y:out"), module("m", "a:in,y:out"))));
        assertProblem("starter: the starter circuit has no module \"m\".",
                problems(NONE, IFACE, NOT_ROWS, "\"starter\": " + netlist(notModule("q"))));
        assertProblemStarting("starter: the starter circuit has an error: ", problems(NONE, IFACE, NOT_ROWS,
                "\"starter\": " + netlist(module("m", "a:in,y:out", inst("g", "FROB", "a=a")))));
        assertProblem("starter: the starter circuit does not match the interface: port y is in, not out.",
                problems(NONE, IFACE, NOT_ROWS, "\"starter\": " + netlist(module("m", "a:in,y:in"))));
    }

    @Test
    void resolvingCollectsProvidedModulesTheirOriginsAndWhatIsUnlocked() {
        String helper = module("helper", "a:in,y:out", inst("g", "NOT", "in=a,out=y"));
        String inv = module("inv", "a:in,y:out", inst("h", "helper", "a=a,y=y"));
        Lesson first = LessonReader.read(lesson(IFACE.replace("\"module\": \"m\"", "\"module\": \"inv\""),
                "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\", \"1\"]], " + inlineRef(netlist(helper, inv))
                        + "}", "\"unlocks\": [\"inv\"]").replace("\"id\": \"t\"", "\"id\": \"first\""));
        Lesson l = read(IFACE, NOT_ROWS, "\"library\": {\"lessons\": [\"first\"], \"modules\": [" + notModule("own")
                + "]}");
        ResolvedLesson r = LessonValidator.resolve(l, Catalog.of(Map.of("first", first), Map.of()));
        assertEquals(List.of("own", "helper", "inv"), r.library().modules().stream().map(Module::name).toList());
        assertEquals(Map.of("own", "this lesson", "helper", "lesson first", "inv", "lesson first"), r.origins());
        assertEquals(Set.of("own", "inv"), r.unlocked());
        assertEquals(Optional.empty(), r.reference());
    }

    @Test
    void dependenciesComeBeforeTheirUsersAndCyclesEnd() {
        Netlist doc = NetlistReader.read(netlist(module("a", "x:in", inst("i", "b", "x=x")),
                module("b", "x:in", inst("i", "a", "x=x"), inst("j", "c", "x=x")), module("c", "x:in")));
        assertEquals(List.of("c", "b", "a"), LessonValidator.withDependencies(doc, "a").stream().map(Module::name)
                .toList());
        assertEquals(List.of(), LessonValidator.withDependencies(doc, "zz"));
    }
}
