package com.darchan.lesson.check;

import com.darchan.lesson.Catalog;
import com.darchan.lesson.FeedbackKind;
import com.darchan.lesson.Lesson;
import com.darchan.lesson.LessonReader;
import com.darchan.lesson.LessonValidator;
import com.darchan.lesson.ResolvedLesson;
import com.darchan.lesson.Value;
import com.darchan.netlist.NetlistReader;
import com.darchan.netlist.Severity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.darchan.lesson.TestLessons.*;
import static org.junit.jupiter.api.Assertions.*;

class LessonCheckerTest {

    static final Catalog NONE = Catalog.of(Map.of(), Map.of());

    static final String NOT_SOLUTION = netlist(notModule("m"));

    /** the y = NAND(a, y) loop: settles while a is 0, oscillates once a is 1 */
    static final String RING = netlist(module("m", "a:in,y:out", inst("g", "NAND", "in0=a,in1=y,out=y")));

    /** interface m: clock clk, input a, output y */
    static final String CLOCKED = "\"interface\": {\"module\": \"m\", \"clock\": \"clk\", \"ports\": [{\"name\":"
            + " \"clk\", \"dir\": \"in\"}, {\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"y\", \"dir\": \"out\"}]}";

    /** a flip-flop on the clock: y is a, one cycle later */
    static final String DELAY = netlist(module("m", "clk:in,a:in,y:out", inst("r", "DFF", "d=a,clk=clk,q=y")));

    static CheckResult check(String solution, String... members) {
        return check(NONE, solution, members);
    }

    static CheckResult check(Catalog catalog, String solution, String... members) {
        return LessonChecker.check(read(members), solution, catalog);
    }

    static CheckResult check(CheckOptions options, String solution, String... members) {
        return LessonChecker.check(LessonValidator.resolve(read(members), NONE), solution, options);
    }

    static Feedback first(CheckResult r) {
        assertFalse(r.items().isEmpty(), r::toString);
        return r.items().get(0);
    }

    @Test
    void aCorrectSolutionPasses() {
        CheckResult r = check(NOT_SOLUTION, IFACE, NOT_ROWS);
        assertTrue(r.passed(), r::toString);
        assertEquals(Stage.CHECK, r.stage());
        assertEquals("Passed: all 2 rows match.", r.message());
        assertEquals(Optional.of(new CheckResult.Steps("row", 2, 2, 0)), r.steps());
        assertEquals(1, r.parts().orElseThrow().total());
        assertEquals(List.of(), r.items());
        assertEquals("t", r.lesson());
        CheckResult one = check(NOT_SOLUTION, IFACE, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"1\","
                + " \"0\"]]}");
        assertEquals("Passed: the row matches.", one.message());
        CheckResult parsed = LessonChecker.check(read(IFACE, NOT_ROWS), NetlistReader.read(NOT_SOLUTION), NONE);
        assertEquals(r, parsed);
    }

    @Test
    void aFileThatIsNotANetlistFailsAtTheReadStage() {
        CheckResult r = check("{\"format\": \"darchan-lesson\", \"version\": 1}", IFACE, NOT_ROWS);
        assertFalse(r.passed());
        assertEquals(Stage.READ, r.stage());
        assertEquals("Your file could not be read as a circuit.", r.message());
        Feedback f = first(r);
        assertEquals(FeedbackKind.INVALID_DOCUMENT, f.kind());
        assertEquals(Optional.of("NL003"), f.code());
        assertEquals(Optional.of("format"), f.location());
        assertEquals(FeedbackKind.INVALID_DOCUMENT.fallbackHint(), f.hint());
        assertEquals(Optional.empty(), r.steps());
        assertEquals(Optional.empty(), r.parts());
        assertEquals(Stage.READ, check("[", IFACE, NOT_ROWS).stage());
    }

    @Test
    void validationErrorsStopTheCheckAndWarningsBecomeNotes() {
        String bad = netlist(module("m", "a:in,y:out", inst("g", "FROB", "in=a,out=y")));
        CheckResult r = check(bad, IFACE, NOT_ROWS);
        assertEquals(Stage.VALIDATE, r.stage());
        assertEquals("Your circuit has 1 error that stops it from being simulated.", r.message());
        Feedback f = first(r);
        assertEquals(FeedbackKind.INVALID_NETLIST, f.kind());
        assertEquals(Severity.ERROR, f.severity());
        assertTrue(f.isError());
        assertTrue(f.code().isPresent());
        String two = netlist(module("m", "a:in,y:out", inst("g", "FROB", "in=a,out=y"), inst("h", "FROB", "in=a")));
        assertEquals("Your circuit has 2 errors that stop it from being simulated.", check(two, IFACE, NOT_ROWS)
                .message());
        String warned = netlist(module("m", "a:in,y:out", inst("g", "NAND", "in0=a,out=y")));
        CheckResult w = check(warned, IFACE, NOT_ROWS, "\"hints\": [{\"code\": \"NL030\", \"text\": \"connect"
                + " {port}\"}]");
        Feedback note = w.items().get(w.items().size() - 1);
        assertEquals(FeedbackKind.NETLIST_NOTE, note.kind());
        assertEquals(Severity.WARNING, note.severity());
        assertFalse(note.isError());
        assertEquals("connect ?", note.hint());
        assertEquals(Optional.of("m/g.in1"), note.location());
    }

    @Test
    void aProvidedModuleMayBeCopiedButNotRedefined() {
        String lib = "\"library\": {\"modules\": [" + notModule("inv") + "]}";
        String user = module("m", "a:in,y:out", inst("i", "inv", "a=a,y=y"));
        assertTrue(check(netlist(notModule("inv"), user), IFACE, NOT_ROWS, lib).passed());
        CheckResult r = check(netlist(module("inv", "a:in,y:out", inst("g", "BUF", "in=a,out=y")), user), IFACE,
                NOT_ROWS, lib);
        assertEquals(Stage.VALIDATE, r.stage());
        Feedback f = first(r);
        assertEquals("your design defines a module \"inv\", but this lesson already provides one (from this lesson)."
                + " Delete your definition or give it another name.", f.message());
        assertEquals(Optional.of("NL010"), f.code());
        assertEquals(Optional.of("inv"), f.location());
    }

    @Test
    void findingsInsideProvidedModulesAreNotTheLearnersBusiness() {
        String half = module("half", "a:in,y:out", inst("g", "NAND", "in0=a,out=y"));
        String lib = "\"library\": {\"modules\": [" + half + "]}";
        CheckResult r = check(netlist(module("m", "a:in,y:out", inst("i", "half", "a=a,y=y"))), IFACE,
                "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\", \"1\"]]}", lib);
        assertTrue(r.passed(), r::toString);
        assertEquals(List.of(), r.items());
    }

    @Test
    void aMissingModuleIsAnInterfaceFailure() {
        CheckResult r = check(netlist(notModule("other")), IFACE, NOT_ROWS);
        assertEquals(Stage.INTERFACE, r.stage());
        assertEquals("Your circuit does not have the interface this lesson asks for.", r.message());
        assertEquals("the lesson's circuit must be a module called \"m\", but your design has no such module. Your"
                + " modules: other.", first(r).message());
        assertEquals("the lesson's circuit must be a module called \"m\", but your design has no such module. Your"
                + " file has no modules.", first(check(netlist(), IFACE, NOT_ROWS)).message());
        String iface = IFACE.replace("\"module\": \"m\"", "\"module\": \"not_gate\"");
        assertEquals("the lesson's circuit must be a module called \"not_gate\", but your design has no such module."
                + " Did you mean \"not_gat\"? Rename it to \"not_gate\".", first(check(netlist(notModule("not_gat")),
                iface, NOT_ROWS)).message());
    }

    @Test
    void portsMustMatchTheInterface() {
        String wide = "\"interface\": {\"module\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\", \"width\": 2},"
                + " {\"name\": \"y\", \"dir\": \"out\"}, {\"name\": \"z\", \"dir\": \"out\", \"width\": 3}]}";
        String vectors = "\"check\": {\"kind\": \"vectors\", \"steps\": [{\"set\": {\"a\": \"0\"}}]}";
        CheckResult r = check(netlist(module("m", "a:in,y:in,zz:out:3,extra:out")), wide, vectors,
                "\"hints\": [{\"kind\": \"wrong_interface\", \"port\": \"a\", \"text\": \"port {port}\"}]");
        assertEquals(Stage.INTERFACE, r.stage());
        List<String> messages = r.items().stream().filter(Feedback::isError).map(Feedback::message).toList();
        assertEquals(List.of(
                "port \"a\" of module m must be 2 bits wide, but yours is 1.",
                "port \"y\" of module m must be an output (\"dir\": \"out\"), but yours is an input (\"dir\": \"in\").",
                "module m needs an output port \"z\" (3 bits), but it has none. Is \"zz\" meant to be \"z\"?",
                "port \"zz\" of module m is not part of this lesson's interface; the ports are a, y, z.",
                "port \"extra\" of module m is not part of this lesson's interface; the ports are a, y, z."), messages);
        assertEquals("port a", first(r).hint());
        assertEquals(Optional.of("m/a"), first(r).location());
        assertEquals(FeedbackKind.WRONG_INTERFACE.fallbackHint(), r.items().get(1).hint());
        CheckResult narrow = check(netlist(module("m", "a:in:2,y:out:2,z:out:3")), wide, vectors);
        assertEquals("port \"y\" of module m must be 1 bit wide, but yours is 2.", first(narrow).message());
        CheckResult in = check(netlist(module("m", "y:out")), IFACE, NOT_ROWS);
        assertEquals("module m needs an input port \"a\", but it has none.", first(in).message());
    }

    static final String LIB_FIRST = "\"interface\": {\"module\": \"inv\", \"ports\": [{\"name\": \"a\", \"dir\":"
            + " \"in\"}, {\"name\": \"y\", \"dir\": \"out\"}]}";

    @Test
    void partsAreCountedAfterFlatteningTheLearnersModules() {
        String helper = module("helper", "a:in,y:out", inst("n1", "NAND", "in0=a,in1=a,out=y"));
        String top = module("m", "a:in,y:out", inst("h", "helper", "a=a,y=y"));
        String parts = "\"parts\": {\"allow\": [{\"type\": \"NAND\", \"max\": 1}, {\"type\": \"NOT\"}], \"max_total\": 1}";
        CheckResult ok = check(netlist(helper, top), IFACE, NOT_ROWS, parts);
        assertTrue(ok.passed(), ok::toString);
        assertEquals(new PartCount(1, Map.of("NAND", 1), Map.of("m", Map.of("NAND", 1), "helper", Map.of("NAND", 1))),
                ok.parts().orElseThrow());
        assertEquals(0, ok.parts().orElseThrow().count("NOT"));

        String twice = module("m", "a:in,y:out", inst("h1", "helper", "a=a,y=b"), inst("h2", "helper", "a=b,y=c"),
                inst("g", "NOT", "in=c,out=y"));
        CheckResult r = check(netlist(helper, twice.replace("\"instances\"", "\"nets\": [{\"name\": \"b\"}, {\"name\":"
                + " \"c\"}], \"instances\"")), IFACE, NOT_ROWS, parts);
        assertEquals(Stage.PARTS, r.stage());
        assertEquals("Your circuit uses more parts than this lesson allows.", r.message());
        assertEquals(List.of("your circuit uses 2 NAND gates (m: 2, helper: 1), but this lesson allows at most 1.",
                        "your circuit uses 3 parts in total, but this lesson allows at most 1."),
                r.items().stream().map(Feedback::message).toList());
        assertEquals(FeedbackKind.TOO_MANY_PARTS, first(r).kind());
        assertEquals("NOT 1, NAND 2", r.parts().orElseThrow().byType().entrySet().stream()
                .map(e -> e.getKey() + " " + e.getValue()).sorted((x, y) -> -x.compareTo(y))
                .reduce((x, y) -> x + ", " + y).orElseThrow());
    }

    @Test
    void disallowedPartsAreReportedWhereTheyArePlaced() {
        String parts = "\"parts\": {\"allow\": [{\"type\": \"NAND\", \"max\": 2}, {\"type\": \"inv\"}]}";
        String lib = "\"library\": {\"modules\": [" + notModule("inv") + "]}";
        String helper = module("helper", "a:in,y:out", inst("x", "XOR", "in0=a,in1=a,out=y"));
        String top = module("m", "a:in,y:out", inst("h", "helper", "a=a,y=y"));
        CheckResult r = check(netlist(helper, top), IFACE, NOT_ROWS, parts, lib);
        assertEquals(Stage.PARTS, r.stage());
        assertEquals("Your circuit uses parts this lesson does not allow.", r.message());
        Feedback f = first(r);
        assertEquals(FeedbackKind.DISALLOWED_PART, f.kind());
        assertEquals("\"x\" in helper is an XOR gate, which this lesson does not allow. Allowed: NAND (at most 2),"
                + " inv.", f.message());
        assertEquals(Optional.of("helper/x"), f.location());

        // a module provided only because an unlocked module uses it is not a part of its own
        String inner = module("inner", "a:in,y:out", inst("g", "NOT", "in=a,out=y"));
        String inv = module("inv", "a:in,y:out", inst("i", "inner", "a=a,y=y"));
        Lesson first = LessonReader.read(lesson(LIB_FIRST, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\","
                + " \"1\"]], " + inlineRef(netlist(inner, inv)) + "}", "\"unlocks\": [\"inv\"]")
                .replace("\"id\": \"t\"", "\"id\": \"first\""));
        Catalog catalog = Catalog.of(Map.of("first", first), Map.of());
        CheckResult hidden = check(catalog, netlist(module("m", "a:in,y:out", inst("p", "inner", "a=a,y=y"))), IFACE,
                NOT_ROWS, "\"library\": {\"lessons\": [\"first\"]}");
        assertEquals("\"p\" in m is a inner, which is not available in this lesson.", first(hidden).message());
        CheckResult viaInv = check(catalog, netlist(module("m", "a:in,y:out", inst("p", "inv", "a=a,y=y"))), IFACE,
                NOT_ROWS, "\"library\": {\"lessons\": [\"first\"]}", "\"parts\": {\"allow\": [{\"type\": \"inv\","
                        + " \"max\": 0}]}");
        assertEquals("your circuit uses 1 inv (m: 1), but this lesson allows at most 0.", first(viaInv).message());
        String two = module("m", "a:in,y:out", inst("p", "inv", "a=a,y=b"), inst("q", "inv", "a=b,y=y"))
                .replace("\"instances\"", "\"nets\": [{\"name\": \"b\"}], \"instances\"");
        CheckResult twoInv = check(catalog, netlist(two), IFACE, "\"check\": {\"kind\": \"truth_table\", \"rows\":"
                + " [[\"0\", \"0\"]]}", "\"library\": {\"lessons\": [\"first\"]}", "\"parts\": {\"allow\": [{\"type\":"
                + " \"inv\", \"max\": 1}]}");
        assertEquals("your circuit uses 2 inv parts (m: 2), but this lesson allows at most 1.",
                first(twoInv).message());
        assertEquals(Map.of("inv", 2), twoInv.parts().orElseThrow().byType());
    }

    @Test
    void unknownAndWrongValuesAreDifferentKinds() {
        String unconnected = netlist(module("m", "a:in,y:out", inst("g", "NAND", "in0=a,out=y")));
        CheckResult r = check(unconnected, IFACE, NOT_ROWS);
        assertEquals("1 of 2 rows is wrong; the first is row 2.", r.message());
        Feedback f = first(r);
        assertEquals(FeedbackKind.UNKNOWN_VALUE, f.kind());
        assertEquals("At row 2 (a=1), output y is X but 0 was expected.", f.message());
        assertEquals(FeedbackKind.UNKNOWN_VALUE.fallbackHint(), f.hint());
        assertEquals(Optional.of("y"), f.location());
        assertEquals(Optional.of(2), f.step());
        assertEquals(Optional.empty(), f.cycle());
        assertEquals(List.of(new com.darchan.lesson.Check.Assignment("a", Value.parse("1"))), f.inputs());
        assertEquals(List.of(new OutputCheck("y", Value.parse("0"), Value.parse("X"), OutputCheck.Status.UNKNOWN)),
                f.outputs());
        // an expected X must be matched exactly, by X
        assertTrue(check(unconnected, IFACE, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\", \"1\"], [\"1\","
                + " \"X\"]]}").passed());
        CheckResult x = check(NOT_SOLUTION, IFACE, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"1\", \"X\"]]}");
        assertEquals(FeedbackKind.WRONG_VALUE, first(x).kind());
        assertEquals("At row 1 (a=1), output y is 0 but X was expected.", first(x).message());
        CheckResult z = check(unconnected, IFACE, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"1\", \"Z\"]]}");
        assertEquals(FeedbackKind.WRONG_VALUE, first(z).kind());
        String floating = netlist(module("m", "a:in,y:out", inst("t", "TRISTATE", "in=a,en=a,out=y")));
        assertTrue(check(floating, IFACE, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\", \"Z\"], [\"1\","
                + " \"1\"]]}").passed());
        CheckResult zUnknown = check(floating, IFACE, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\","
                + " \"0\"]]}");
        assertEquals(FeedbackKind.UNKNOWN_VALUE, first(zUnknown).kind());
    }

    static final String TWO_OUT = "\"interface\": {\"module\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\","
            + " \"width\": 2}, {\"name\": \"p\", \"dir\": \"out\", \"width\": 2}, {\"name\": \"q\", \"dir\": \"out\"}]}";

    /** p = a, q = X (an unconnected NAND input) */
    static final String TWO_OUT_SOLUTION = netlist(module("m", "a:in:2,p:out:2,q:out", inst("b", "BUF",
            "in=a,out=p").replace("}}", "}, \"params\": {\"width\": 2}}"), inst("g", "NAND", "out=q")));

    @Test
    void dontCareBitsAreNotComparedAndUnknownOutputsComeFirst() {
        CheckResult ok = check(TWO_OUT_SOLUTION, TWO_OUT, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0b10\","
                + " \"0b1-\", \"-\"], [\"0b01\", \"-\", \"X\"]]}");
        assertTrue(ok.passed(), ok::toString);
        CheckResult r = check(TWO_OUT_SOLUTION, TWO_OUT, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0b10\","
                + " \"0b00\", \"1\"]]}", "\"hints\": [{\"port\": \"p\", \"text\": \"{port}: {actual} not {expected}\"},"
                + " {\"kind\": \"unknown_value\", \"port\": \"q\", \"text\": \"{port} is {actual} at {inputs}\"}]");
        Feedback f = first(r);
        assertEquals(FeedbackKind.UNKNOWN_VALUE, f.kind());
        assertEquals("At row 1 (a=0b10), output p is 0b10 but 0b00 was expected; output q is X but 1 was expected.",
                f.message());
        assertEquals(Optional.of("q"), f.location());
        assertEquals("q is X at a=0b10", f.hint());
        CheckResult p = check(TWO_OUT_SOLUTION, TWO_OUT, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0b10\","
                + " \"0\", \"X\"]]}", "\"hints\": [{\"port\": \"p\", \"text\": \"{port}: {actual} not {expected}\"}]");
        assertEquals("p: 0b10 not 0b00", first(p).hint());
        assertEquals("0b00", first(p).wave().orElseThrow().signals().get(1).expected().get(0).toString());
    }

    @Test
    void itemsAreCappedAndTheWaveformIsAWindow() {
        String rows = "\"check\": {\"kind\": \"truth_table\", \"inputs\": [\"a\"], \"rows\": [[\"0\", \"0\"], [\"1\","
                + " \"1\"], [\"0\", \"0\"], [\"1\", \"1\"], [\"0\", \"1\"]]}";
        CheckResult r = check(new CheckOptions(2, 2), NOT_SOLUTION, IFACE, rows);
        assertEquals("4 of 5 rows are wrong; the first is row 1.", r.message());
        assertEquals(Optional.of(new CheckResult.Steps("row", 5, 5, 4)), r.steps());
        assertEquals(2, r.items().size());
        assertEquals(2, r.omitted() + r.items().size());
        assertEquals(List.of(1), first(r).wave().orElseThrow().steps());
        assertEquals(Optional.empty(), r.items().get(1).wave());
        CheckResult late = check(new CheckOptions(20, 2), NOT_SOLUTION, IFACE, "\"check\": {\"kind\": \"truth_table\","
                + " \"rows\": [[\"0\", \"1\"], [\"1\", \"0\"], [\"0\", \"1\"], [\"1\", \"1\"]]}");
        Waveform w = first(late).wave().orElseThrow();
        assertEquals(List.of(3, 4), w.steps());
        assertEquals(List.of(), w.ticks());
        assertEquals(List.of("a", "y"), w.signals().stream().map(Waveform.Signal::name).toList());
        assertEquals(List.of(), w.signals().get(0).expected());
        assertEquals(List.of(Value.parse("1"), Value.parse("1")), w.signals().get(1).expected());
        assertThrows(IllegalArgumentException.class, () -> new CheckOptions(0, 1));
        assertThrows(IllegalArgumentException.class, () -> new CheckOptions(1, 0));
    }

    @Test
    void notesAreKeptWithinTheCapAfterErrors() {
        String unconnected = netlist(module("m", "a:in,y:out", inst("g", "NAND", "in0=a,out=y")));
        CheckResult r = check(new CheckOptions(1, 4), unconnected, IFACE, NOT_ROWS);
        assertEquals(1, r.items().size());
        assertEquals(1, r.omitted());
        assertEquals(FeedbackKind.UNKNOWN_VALUE, first(r).kind());
        assertEquals(List.of(first(r)), r.errors());
    }

    @Test
    void vectorsWithAClock() {
        String steps = "\"check\": {\"kind\": \"vectors\", \"steps\": [{\"set\": {\"a\": \"1\"}, \"expect\": {\"y\":"
                + " \"0\"}}, {\"tick\": true, \"expect\": {\"y\": \"1\"}}, {\"set\": {\"a\": \"0\"}, \"expect\": {\"y\":"
                + " \"1\"}}, {\"tick\": true, \"expect\": {\"y\": \"0\"}}]}";
        CheckResult ok = check(DELAY, CLOCKED, steps);
        assertTrue(ok.passed(), ok::toString);
        assertEquals("Passed: all 4 steps match.", ok.message());
        String direct = netlist(module("m", "clk:in,a:in,y:out", inst("b", "BUF", "in=a,out=y")));
        CheckResult r = check(direct, CLOCKED, steps, "\"hints\": [{\"kind\": \"wrong_value\", \"text\": \"cycle"
                + " {cycle}, step {step}\"}]");
        assertEquals("2 of 4 steps are wrong; the first is step 1.", r.message());
        Feedback f = first(r);
        assertEquals("At step 1 (before the first clock cycle; a=1), output y is 1 but 0 was expected.", f.message());
        assertEquals(Optional.of(0), f.cycle());
        assertEquals("cycle 0, step 1", f.hint());
        assertEquals("At step 3 (after clock cycle 1; a=0), output y is 0 but 1 was expected.",
                r.items().get(1).message());
        assertEquals("cycle 1, step 3", r.items().get(1).hint());
        assertEquals(List.of(false), f.wave().orElseThrow().ticks());
    }

    @Test
    void aClockThatIsNotANetlistClockIsDrivenAsAnInput() {
        // a D latch from gates, open while clk is 1: after a cycle (clk up and down) it holds d
        String latch = netlist(module("m", "clk:in,a:in,y:out",
                inst("i", "NOT", "in=a,out=na"), inst("gs", "NAND", "in0=a,in1=clk,out=s"),
                inst("gr", "NAND", "in0=na,in1=clk,out=r"), inst("q", "NAND", "in0=s,in1=qb,out=y"),
                inst("gqb", "NAND", "in0=r,in1=y,out=qb")).replace("\"instances\"", "\"nets\": [{\"name\": \"na\"},"
                + " {\"name\": \"s\"}, {\"name\": \"r\"}, {\"name\": \"qb\"}], \"instances\""));
        String steps = "\"check\": {\"kind\": \"vectors\", \"steps\": [{\"set\": {\"a\": \"1\"}, \"tick\": true,"
                + " \"expect\": {\"y\": \"1\"}}, {\"set\": {\"a\": \"0\"}, \"expect\": {\"y\": \"1\"}}, {\"tick\": true,"
                + " \"expect\": {\"y\": \"0\"}}]}";
        CheckResult r = check(latch, CLOCKED, steps);
        assertTrue(r.passed(), r::toString);
        CheckResult cmp = check(latch, CLOCKED, "\"check\": {\"kind\": \"reference\", \"stimulus\": {\"seed\": 3,"
                + " \"steps\": 10}, " + inlineRef(netlist(module("m", "clk:in,a:in,y:out", inst("r", "DFF",
                "d=a,clk=clk,q=y")))) + "}");
        assertEquals(Stage.CHECK, cmp.stage());
        assertTrue(cmp.passed(), cmp::toString);
    }

    @Test
    void aCircuitThatNeverSettlesFailsAtThatStep() {
        CheckResult rows = check(RING, IFACE, NOT_ROWS);
        assertEquals("Your circuit did not settle at row 2.", rows.message());
        Feedback f = first(rows);
        assertEquals(FeedbackKind.OSCILLATION, f.kind());
        assertEquals("At row 2 (a=1), your circuit never settled: some signals kept changing.", f.message());
        assertEquals(FeedbackKind.OSCILLATION.fallbackHint(), f.hint());
        assertEquals(List.of(1), f.wave().orElseThrow().steps());
        assertEquals(Optional.of(new CheckResult.Steps("row", 2, 2, 1)), rows.steps());
        CheckResult vectors = check(RING, IFACE, "\"check\": {\"kind\": \"vectors\", \"steps\": [{\"set\": {\"a\":"
                + " \"1\"}}, {\"set\": {\"a\": \"0\"}, \"expect\": {\"y\": \"0\"}}, {\"set\": {\"a\": \"1\"}}]}",
                "\"hints\": [{\"kind\": \"oscillation\", \"text\": \"loop at {step}: {inputs}\"}]");
        assertEquals("2 of 3 steps are wrong; the first is step 2.", vectors.message());
        assertEquals("loop at 3: a=1", vectors.items().get(1).hint());
        CheckResult cmp = check(RING, IFACE, "\"check\": {\"kind\": \"reference\", \"stimulus\": \"exhaustive\", "
                + inlineRef(NOT_SOLUTION) + "}");
        assertEquals("Your circuit did not settle at step 2.", cmp.message());
        assertEquals(Optional.of(2), first(cmp).step());
        assertEquals(List.of(1), first(cmp).wave().orElseThrow().steps());
        assertEquals(Optional.of(new CheckResult.Steps("step", 2, 2, 1)), cmp.steps());
    }

    /** y = NAND(q, y) with q a flip-flop loading 1: the loop starts at the first clock edge */
    static final String CLOCKED_RING = netlist(module("m", "clk:in,a:in,y:out", inst("one", "CONST", "out=h")
            .replace("}}", "}, \"params\": {\"value\": \"1\"}}"), inst("r", "DFF", "d=h,clk=clk,q=q"),
            inst("g", "NAND", "in0=q,in1=y,out=y")).replace("\"instances\"", "\"nets\": [{\"name\": \"h\"}, {\"name\":"
            + " \"q\"}], \"instances\""));

    @Test
    void aClockedCircuitCanFailToSettleAtTheFirstStep() {
        CheckResult r = check(CLOCKED_RING, CLOCKED, "\"check\": {\"kind\": \"reference\", \"stimulus\": {\"seed\": 1,"
                + " \"steps\": 4}, " + inlineRef(DELAY) + "}");
        assertEquals("Your circuit did not settle at step 1.", r.message());
        assertEquals(Optional.empty(), first(r).wave());
        String ref = "\"check\": {\"kind\": \"reference\", \"stimulus\": {\"seed\": 1, \"steps\": 4}, "
                + inlineRef(CLOCKED_RING) + "}";
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> check(DELAY, CLOCKED, ref));
        assertEquals("the reference of lesson t does not settle at step 1", e.getMessage());
    }

    @Test
    void aReferenceThatNeverSettlesIsTheLessonsFault() {
        IllegalStateException table = assertThrows(IllegalStateException.class, () -> check(NOT_SOLUTION, IFACE,
                "\"check\": {\"kind\": \"truth_table\", \"rows\": \"exhaustive\", " + inlineRef(RING) + "}"));
        assertEquals("the reference of lesson t does not settle for a=1", table.getMessage());
        IllegalStateException cmp = assertThrows(IllegalStateException.class, () -> check(NOT_SOLUTION, IFACE,
                "\"check\": {\"kind\": \"reference\", \"stimulus\": \"exhaustive\", " + inlineRef(RING) + "}"));
        assertEquals("the reference of lesson t does not settle at step 2", cmp.getMessage());
    }

    @Test
    void referenceComparison() {
        String exhaustive = "\"check\": {\"kind\": \"reference\", \"stimulus\": \"exhaustive\", "
                + inlineRef(NOT_SOLUTION) + "}";
        CheckResult ok = check(NOT_SOLUTION, IFACE, exhaustive);
        assertTrue(ok.passed());
        assertEquals("Passed: your circuit matches the reference for all 2 input combinations.", ok.message());
        assertEquals(Optional.of(new CheckResult.Steps("step", 2, 2, 0)), ok.steps());
        String buf = netlist(module("m", "a:in,y:out", inst("b", "BUF", "in=a,out=y")));
        CheckResult r = check(buf, IFACE, exhaustive);
        assertEquals("Your circuit differs from the reference at step 1 of 2 (the comparison stops at the first"
                + " difference).", r.message());
        Feedback f = first(r);
        assertEquals("At step 1 (a=0), output y is 0 but 1 was expected.", f.message());
        assertEquals(List.of(1), f.wave().orElseThrow().steps());
        assertEquals(Optional.of(new CheckResult.Steps("step", 2, 1, 1)), r.steps());
        String random = "\"check\": {\"kind\": \"reference\", \"stimulus\": {\"seed\": 7, \"steps\": 9}, "
                + inlineRef(NOT_SOLUTION) + "}";
        assertEquals("Passed: your circuit matches the reference for 9 random steps (seed 7).",
                check(NOT_SOLUTION, IFACE, random).message());
        CheckResult once = check(DELAY, "\"interface\": {\"module\": \"m\", \"clock\": \"clk\", \"ports\": [{\"name\":"
                + " \"clk\", \"dir\": \"in\"}, {\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"y\", \"dir\": \"out\"}]}",
                exhaustive.replace(NOT_SOLUTION, DELAY));
        assertEquals("Passed: your circuit matches the reference for all 2 input combinations.", once.message());
    }

    @Test
    void aClockedComparisonReportsTheCycleAndAWindowOfSteps() {
        // y = 0: right only while a is 0
        String direct = netlist(module("m", "clk:in,a:in,y:out", inst("c", "CONST", "out=y").replace("}}", "},"
                + " \"params\": {\"value\": \"0\"}}")));
        String random = "\"check\": {\"kind\": \"reference\", \"stimulus\": {\"seed\": 11, \"steps\": 40}, "
                + inlineRef(DELAY) + "}";
        CheckResult r = check(new CheckOptions(20, 3), direct, CLOCKED, random);
        Feedback f = first(r);
        int step = f.step().orElseThrow();
        assertEquals(Optional.of(step), f.cycle());
        assertTrue(f.message().startsWith("At step " + step + " (after clock cycle " + step + "; a="), f.message());
        Waveform w = f.wave().orElseThrow();
        assertEquals(Math.min(step, 3), w.steps().size());
        assertEquals(step, w.steps().get(w.steps().size() - 1));
        assertTrue(w.ticks().stream().allMatch(t -> t));
        assertEquals(r, check(new CheckOptions(20, 3), direct, CLOCKED, random), "deterministic");
        String noInputs = "\"interface\": {\"module\": \"m\", \"clock\": \"clk\", \"ports\": [{\"name\": \"clk\","
                + " \"dir\": \"in\"}, {\"name\": \"y\", \"dir\": \"out\"}]}";
        String zero = netlist(module("m", "clk:in,y:out", inst("c", "CONST", "out=y").replace("}}", "}, \"params\":"
                + " {\"value\": \"0\"}}")));
        CheckResult single = check(zero, noInputs, "\"check\": {\"kind\": \"reference\", \"stimulus\": \"exhaustive\", "
                + inlineRef(zero) + "}");
        assertEquals("Passed: your circuit matches the reference.", single.message());
    }

    @Test
    void selfCheckRunsTheReferenceThroughTheCheck() {
        Lesson l = read(IFACE, "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\", \"1\"], [\"1\", \"1\"]], "
                + inlineRef(NOT_SOLUTION) + "}");
        CheckResult r = LessonChecker.selfCheck(l, NONE);
        assertFalse(r.passed());
        assertEquals(Optional.empty(), r.parts());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> LessonChecker.selfCheck(read(IFACE, NOT_ROWS), NONE));
        assertEquals("lesson t has no reference", e.getMessage());
    }

    @Test
    void resolvedLessonsCanBeReused() {
        ResolvedLesson l = LessonValidator.resolve(read(IFACE, NOT_ROWS), NONE);
        assertTrue(LessonChecker.check(l, NOT_SOLUTION, CheckOptions.DEFAULT).passed());
        assertFalse(LessonChecker.check(l, RING, CheckOptions.DEFAULT).passed());
        assertEquals(20, CheckOptions.DEFAULT.maxItems());
        assertEquals(4, CheckOptions.DEFAULT.waveSteps());
    }

    @Test
    void aTruthTableMayCheckSomeOutputsInItsOwnColumnOrder() {
        CheckResult r = check(TWO_OUT_SOLUTION, TWO_OUT, "\"check\": {\"kind\": \"truth_table\", \"inputs\": [\"a\"],"
                + " \"outputs\": [\"p\"], \"rows\": [[\"0b10\", \"0b10\"], [\"0b11\", \"0b01\"]]}");
        assertEquals("1 of 2 rows is wrong; the first is row 2.", r.message());
        assertEquals(List.of("p"), first(r).outputs().stream().map(OutputCheck::port).toList());
        Waveform.Signal q = first(r).wave().orElseThrow().signals().get(2);
        assertEquals("q", q.name());
        assertEquals(List.of(Value.parse("-"), Value.parse("-")), q.expected());
    }

    @Test
    void aLessonWithOnlyAClockReportsStepsWithoutInputs() {
        String iface = "\"interface\": {\"module\": \"m\", \"clock\": \"clk\", \"ports\": [{\"name\": \"clk\","
                + " \"dir\": \"in\"}, {\"name\": \"y\", \"dir\": \"out\"}]}";
        // a flip-flop that toggles: 0, then 1 after the first cycle
        String toggle = netlist(module("m", "clk:in,y:out", inst("r", "DFF", "d=n,clk=clk,q=y"),
                inst("i", "NOT", "in=y,out=n")).replace("\"instances\"", "\"nets\": [{\"name\": \"n\"}],"
                + " \"instances\""));
        CheckResult r = check(toggle, iface, "\"check\": {\"kind\": \"vectors\", \"steps\": [{\"expect\": {\"y\":"
                + " \"1\"}}, {\"tick\": true, \"expect\": {\"y\": \"0\"}}]}");
        assertEquals("At step 1 (before the first clock cycle), output y is 0 but 1 was expected.", first(r).message());
        assertEquals("At step 2 (after clock cycle 1), output y is 1 but 0 was expected.", r.items().get(1).message());
        String plain = "\"interface\": {\"module\": \"m\", \"ports\": [{\"name\": \"y\", \"dir\": \"out\"}]}";
        String zero = netlist(module("m", "y:out", inst("c", "CONST", "out=y").replace("}}", "}, \"params\":"
                + " {\"value\": \"0\"}}")));
        CheckResult p = check(zero, plain, "\"check\": {\"kind\": \"vectors\", \"steps\": [{\"expect\": {\"y\":"
                + " \"1\"}}]}");
        assertEquals("At step 1, output y is 0 but 1 was expected.", first(p).message());
    }
}
