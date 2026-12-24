package com.darchan.lesson;

import com.darchan.netlist.Direction;
import com.darchan.netlist.Port;
import com.darchan.netlist.json.JsonValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class LessonReaderWriterTest {

    /** every member a lesson can have, in canonical layout */
    static final String FULL = """
            {
              "format": "darchan-lesson",
              "version": 1,
              "id": "ch9-full",
              "title": "Everything",
              "chapter": 9,
              "meta": {"author": "test", "tags": [1, 2.50, null]},
              "goal": "Use *everything*.\\nSecond line.",
              "interface": {
                "module": "thing",
                "clock": "clk",
                "ports": [
                  {"name": "clk", "dir": "in"},
                  {"name": "d", "dir": "in", "width": 4},
                  {"name": "q", "dir": "out", "width": 4}
                ]
              },
              "parts": {
                "allow": [
                  {"type": "DFF", "max": 1},
                  {"type": "inv4"}
                ],
                "max_total": 3
              },
              "starter": {
                "format": "darchan-netlist",
                "version": 1,
                "top": "thing",
                "modules": [
                  {
                    "name": "thing",
                    "ports": [
                      {"name": "clk", "dir": "in"},
                      {"name": "d", "dir": "in", "width": 4, "meta": {"layout": {"x": 0, "y": 0}}},
                      {"name": "q", "dir": "out", "width": 4}
                    ]
                  }
                ]
              },
              "library": {
                "lessons": ["ch1-not", "ch2-half-adder"],
                "modules": [
                  {
                    "name": "inv4",
                    "meta": {"doc": "four inverters"},
                    "ports": [
                      {"name": "a", "dir": "in", "width": 4},
                      {"name": "y", "dir": "out", "width": 4}
                    ],
                    "instances": [
                      {"name": "n", "type": "NOT", "params": {"width": 4}, "pins": {"in": "a", "out": "y"}}
                    ]
                  }
                ]
              },
              "check": {
                "kind": "vectors",
                "steps": [
                  {"set": {"d": "0b0101"}, "expect": {"q": "0"}},
                  {"tick": true, "expect": {"q": "0b01X-"}},
                  {"set": {"d": "Z"}}
                ],
                "reference": {
                  "module": "thing",
                  "netlist": {
                    "format": "darchan-netlist",
                    "version": 1,
                    "modules": [
                      {
                        "name": "thing",
                        "ports": [
                          {"name": "clk", "dir": "in"},
                          {"name": "d", "dir": "in", "width": 4},
                          {"name": "q", "dir": "out", "width": 4}
                        ],
                        "instances": [
                          {"name": "r", "type": "DFF", "params": {"width": 4}, "pins": {"d": "d", "clk": "clk", "q": "q"}}
                        ]
                      }
                    ]
                  }
                }
              },
              "hints": [
                {"kind": "wrong_value", "code": "NL030", "port": "q", "text": "q is {actual}, expected {expected} \\"quoted\\""},
                {"code": "NL021", "text": "two drivers"},
                {"port": "q", "text": "about q"}
              ],
              "unlocks": ["thing"]
            }
            """;

    static final String TRUTH_TABLE = """
              "check": {
                "kind": "truth_table",
                "inputs": ["d"],
                "outputs": ["q"],
                "rows": [
                  ["0b0000", "0b1111"],
                  ["1", "-"]
                ]
              },
            """;

    static final String EXHAUSTIVE = """
              "check": {
                "kind": "truth_table",
                "rows": "exhaustive",
                "reference": {"library": "arith", "module": "half_adder"}
              },
            """;

    static final String RANDOM = """
              "check": {
                "kind": "reference",
                "stimulus": {"seed": -7, "steps": 12},
                "reference": {"library": "arith"}
              },
            """;

    static final String EXHAUSTIVE_COMPARE = """
              "check": {
                "kind": "reference",
                "stimulus": "exhaustive",
                "reference": {"library": "storage", "module": "register8"}
              },
            """;

    static String withCheck(String check) {
        int from = FULL.indexOf("  \"check\": {");
        int to = FULL.indexOf("  \"hints\": [");
        return FULL.substring(0, from) + check + FULL.substring(to);
    }

    @Test
    void readsEveryMember() {
        Lesson l = LessonReader.read(FULL);
        assertEquals(Lesson.VERSION, l.version());
        assertEquals("ch9-full", l.id());
        assertEquals("Everything", l.title());
        assertEquals(9, l.chapter());
        assertEquals(Optional.of(new JsonValue.Str("test")), l.meta().get("author"));
        assertEquals("Use *everything*.\nSecond line.", l.goal());
        assertEquals("thing", l.iface().module());
        assertEquals(Optional.of("clk"), l.iface().clock());
        assertEquals(new Port("d", Direction.IN, 4), l.iface().port("d").orElseThrow());
        assertEquals(List.of("d"), l.iface().inputs().stream().map(Port::name).toList());
        assertEquals(List.of("q"), l.iface().outputs().stream().map(Port::name).toList());
        PartRules parts = l.parts().orElseThrow();
        assertEquals(Optional.of(3), parts.maxTotal());
        assertEquals(Optional.of(1), parts.limit("DFF").orElseThrow().max());
        assertEquals(Optional.empty(), parts.limit("inv4").orElseThrow().max());
        assertTrue(parts.allows("inv4"));
        assertFalse(parts.allows("NAND"));
        assertTrue(new PartRules(List.of(), Optional.empty()).allows("NAND"));
        assertEquals("thing", l.starter().orElseThrow().top().orElseThrow());
        assertEquals(List.of("ch1-not", "ch2-half-adder"), l.library().lessons());
        assertEquals("inv4", l.library().modules().get(0).name());
        assertFalse(l.library().isEmpty());
        Check.Vectors v = (Check.Vectors) l.check();
        assertEquals("vectors", v.kind());
        assertEquals(3, v.steps().size());
        assertTrue(v.steps().get(1).tick());
        assertEquals(List.of(), v.steps().get(1).set());
        assertEquals(new Check.Assignment("q", Value.parse("0b01X-")), v.steps().get(1).expect().get(0));
        Reference.Inline ref = (Reference.Inline) v.reference().orElseThrow();
        assertEquals(Optional.of("thing"), ref.module());
        assertEquals("thing", ref.moduleOr("other"));
        Hint h = l.hints().get(0);
        assertEquals(Optional.of(FeedbackKind.WRONG_VALUE), h.kind());
        assertEquals(Optional.of("NL030"), h.code());
        assertEquals(Optional.of("q"), h.port());
        assertEquals(3, h.specificity());
        assertEquals(1, l.hints().get(1).specificity());
        assertEquals(List.of("thing"), l.unlocks());
    }

    @Test
    void writingIsTheExactInverseOfReading() {
        for (String doc : List.of(FULL, withCheck(TRUTH_TABLE), withCheck(EXHAUSTIVE), withCheck(RANDOM),
                withCheck(EXHAUSTIVE_COMPARE))) {
            Lesson l = LessonReader.read(doc);
            assertEquals(doc, LessonWriter.write(l));
            assertEquals(l, LessonReader.read(LessonWriter.write(l)));
        }
    }

    @Test
    void readsEveryCheckKind() {
        Check.TruthTable t = (Check.TruthTable) LessonReader.read(withCheck(TRUTH_TABLE)).check();
        assertEquals("truth_table", t.kind());
        assertEquals(List.of("d"), t.inputs());
        assertEquals(List.of("q"), t.outputs());
        assertEquals(Value.parse("-"), t.rows().get(1).get(1));
        assertFalse(t.exhaustive());
        assertEquals(Optional.empty(), t.reference());
        Check.TruthTable e = (Check.TruthTable) LessonReader.read(withCheck(EXHAUSTIVE)).check();
        assertTrue(e.exhaustive());
        assertEquals(new Reference.FromLibrary("arith", Optional.of("half_adder")), e.reference().orElseThrow());
        Check.Compare c = (Check.Compare) LessonReader.read(withCheck(RANDOM)).check();
        assertEquals("reference", c.kind());
        assertEquals(new Check.Random(-7, 12), c.stimulus());
        assertEquals("thing", c.reference().orElseThrow().moduleOr("thing"));
        assertEquals(new Check.Exhaustive(), ((Check.Compare) LessonReader.read(withCheck(EXHAUSTIVE_COMPARE)).check())
                .stimulus());
    }

    @Test
    void defaultsAreLeftOut() {
        String minimal = """
                {
                  "format": "darchan-lesson",
                  "version": 1,
                  "id": "m",
                  "title": "Minimal",
                  "chapter": 1,
                  "goal": "g",
                  "interface": {
                    "module": "m",
                    "ports": [
                      {"name": "y", "dir": "out"}
                    ]
                  },
                  "check": {
                    "kind": "vectors",
                    "steps": [
                      {}
                    ]
                  }
                }
                """;
        Lesson l = LessonReader.read(minimal);
        assertEquals(Optional.empty(), l.parts());
        assertEquals(Optional.empty(), l.starter());
        assertTrue(l.library().isEmpty());
        assertEquals(List.of(), l.hints());
        assertEquals(List.of(), l.unlocks());
        assertTrue(l.meta().isEmpty());
        assertEquals(minimal, LessonWriter.write(l));
        Lesson nulls = new Lesson(1, "m", "t", 1, null, "g", l.iface(), Optional.empty(), Optional.empty(), null,
                l.check(), List.of(), List.of());
        assertEquals(JsonValue.Obj.EMPTY, nulls.meta());
        assertEquals(Library.EMPTY, nulls.library());
        PartRules onlyTotal = new PartRules(List.of(), Optional.of(2));
        Lesson total = new Lesson(1, "m", "t", 1, null, "g", l.iface(), Optional.of(onlyTotal), Optional.empty(), null,
                l.check(), List.of(), List.of());
        assertTrue(LessonWriter.write(total).contains("  \"parts\": {\n    \"max_total\": 2\n  },\n"));
        assertEquals(total, LessonReader.read(LessonWriter.write(total)));
    }

    @Test
    void readsAndWritesFiles(@TempDir Path dir) throws Exception {
        Path f = dir.resolve("l.json");
        LessonWriter.write(LessonReader.read(FULL), f);
        assertEquals(FULL, Files.readString(f));
        assertEquals("ch9-full", LessonReader.read(f).id());
        UncheckedIOException e = assertThrows(UncheckedIOException.class, () -> LessonReader.read(dir.resolve("no")));
        assertTrue(e.getMessage().startsWith("cannot read "), e.getMessage());
        assertThrows(UncheckedIOException.class, () -> LessonWriter.write(LessonReader.read(FULL), dir));
    }

    static String doc(String members) {
        return "{\"format\": \"darchan-lesson\", \"version\": 1, \"id\": \"t\", \"title\": \"T\", \"chapter\": 1,"
                + " \"goal\": \"g\", \"interface\": {\"module\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\"},"
                + " {\"name\": \"y\", \"dir\": \"out\"}]}" + members + "}";
    }

    static final String ROWS = ", \"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\", \"1\"]]}";

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {                                                         | line 1, column 2 | the file is not valid JSON
            []                                                        | (document)       | the document must be a JSON object { ... }, not a array.
            {"version": 1}                                            | format           | the document needs "format": "darchan-lesson" (is this a lesson file?).
            {"format": "darchan-netlist", "version": 1}               | format           | "format" must be "darchan-lesson"; this file says "darchan-netlist".
            {"format": 3}                                             | format           | "format" must be "darchan-lesson"; this file says 3.
            {"format": "darchan-lesson"}                              | version          | the document needs a format version: "version": 1.
            {"format": "darchan-lesson", "version": "1"}              | version          | "version" must be a whole number, not "1".
            {"format": "darchan-lesson", "version": 2}                | version          | this file uses lesson format version 2, but this program reads version 1.
            {"format": "darchan-lesson", "version": 1, "titel": "x"}  | titel            | the document has an unknown member "titel". Did you mean "title"?
            {"format": "darchan-lesson", "version": 1, "zzzzzzzz": 1} | zzzzzzzz         | the document has an unknown member "zzzzzzzz". Allowed: chapter, check, format, goal, hints, id, interface, library, meta, parts, starter, title, unlocks, version.
            {"format": "darchan-lesson", "version": 1}                | id               | the document needs "id".
            {"format": "darchan-lesson", "version": 1, "id": true}    | id               | "id" must be lower-case letters, digits, - and _, starting with a letter or digit (such as "ch1-not"), not true.
            """)
    void reportsDocumentProblems(String text, String path, String message) {
        LessonFormatException e = assertThrows(LessonFormatException.class, () -> LessonReader.read(text));
        assertEquals(path.equals("(document)") ? "" : path, e.path());
        assertTrue(e.detail().startsWith(message), e.detail());
        assertTrue(e.getMessage().startsWith(path + ": "), e.getMessage());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            , "meta": 1                                                                   | meta                    | "meta" must be a JSON object { ... }, not 1.
            , "parts": {"allow": [{"type": "NAND", "max": 1.5}]}                          | parts.allow[0].max      | "max" must be a whole number from 0, not 1.5.
            , "parts": {"allow": [3]}                                                     | parts.allow[0]          | an allowed part must be a JSON object { ... }, not 3.
            , "parts": {"allow": {}}                                                      | parts.allow             | "allow" must be a JSON array [ ... ], not a object.
            , "library": {"lessons": [7]}                                                 | library.lessons[0]      | a lesson id must be lower-case letters, digits, - and _ (such as "ch2-half-adder"), not 7.
            , "library": {"modules": [{"name": "q", "ports": [{"name": "a"}]}]}           | library.modules[0].ports[0].dir | port "a" of module "q" needs "dir".
            , "library": {"modules": {}}                                                  | library.modules         | "modules" must be a JSON array [ ... ], not a object.
            , "starter": {"format": "darchan-netlist", "version": 1}                      | starter.modules         | the document needs "modules": [ ... ] (a list of module definitions).
            , "starter": []                                                               | starter                 | the document must be a JSON object { ... }, not a array.
            , "hints": [{"kind": 1, "text": "t"}]                                         | hints[0].kind           | "kind" must be one of invalid_document, invalid_netlist, netlist_note, wrong_interface, disallowed_part, too_many_parts, oscillation, wrong_value, unknown_value, not 1.
            , "hints": [{"code": 30, "text": "t"}]                                        | hints[0].code           | "code" must be a netlist diagnostic code such as "NL030", not 30.
            , "hints": [{"port": "y"}]                                                    | hints[0].text           | a hint needs "text".
            , "hints": [{"text": "t"}]                                                    | hints[0]                | a hint needs at least one of "kind", "code" and "port" to say when it applies.
            , "hints": {}                                                                 | hints                   | "hints" of the document must be a JSON array [ ... ], not a object.
            , "unlocks": ["a b"]                                                          | unlocks[0]              | a module name in "unlocks" must be a name made of letters, digits and _ that does not start with a digit (such as "sum"), not "a b".
            """)
    void reportsMemberProblems(String members, String path, String message) {
        LessonFormatException e = assertThrows(LessonFormatException.class, () -> LessonReader.read(doc(ROWS
                + members)));
        assertEquals(path, e.path());
        assertEquals(message, e.detail());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"kind": "truth_table", "rows": 5}                                             | check.rows              | "rows" must be a list of rows such as ["0", "1"], or "exhaustive", not 5.
            {"kind": "truth_table", "rows": [["0", "1"], 2]}                               | check.rows[1]           | a row must be a JSON array [ ... ], not 2.
            {"kind": "truth_table", "rows": [["0", "11"]]}                                 | check.rows[0][1]        | "11" is not a value: write one digit 0, 1, X, Z or - (don't care), or 0b followed by one digit per bit, most significant first, such as "0b01X-".
            {"kind": "truth_table", "rows": [["0", "1"]], "inputs": [1]}                   | check.inputs[0]         | an input column must be a name made of letters, digits and _ that does not start with a digit (such as "sum"), not 1.
            {"kind": "vectors", "steps": [{"tick": "yes"}]}                                | check.steps[0].tick     | "tick" must be true or false, not "yes".
            {"kind": "vectors", "steps": [{"set": []}]}                                    | check.steps[0].set      | "set" must be a JSON object { ... }, not a array.
            {"kind": "vectors"}                                                            | check.steps             | a vectors check needs "steps".
            {"kind": "reference", "reference": {"library": "a"}, "stimulus": 1}            | check.stimulus          | "stimulus" must be "exhaustive" or {"seed": N, "steps": N} (seeded random inputs), not 1.
            {"kind": "reference", "reference": {"library": "a"}, "stimulus": {"seed": 1, "steps": 1000001}} | check.stimulus.steps | "steps" must be a whole number from 1 to 1000000, not 1000001.
            {"kind": "reference", "reference": {"library": "a"}, "stimulus": {"steps": 1}} | check.stimulus.seed     | a random stimulus needs "seed".
            {"kind": "reference", "reference": {"library": "a"}, "stimulus": {"seed": 1, "steps": 1, "x": 1}} | check.stimulus.x | "stimulus" has an unknown member "x". Allowed: seed, steps.
            {"kind": "reference", "reference": {"module": "m"}, "stimulus": "exhaustive"}  | check.reference         | a reference needs either "library" (the id of a netlist library such as "arith") or "netlist" (a netlist document), not neither.
            {"kind": "reference", "reference": {"library": "x", "netlist": 1}, "stimulus": "exhaustive"} | check.reference | a reference needs either "library" (the id of a netlist library such as "arith") or "netlist" (a netlist document), not both.
            {"kind": "reference", "reference": {"library": 1}, "stimulus": "exhaustive"}   | check.reference.library | a library id must be lower-case letters, digits, - and _ (such as "arith"), not 1.
            {"kind": "reference", "reference": {"netlist": {"format": "darchan-netlist", "version": 1, "modules": [{"name": "1"}]}}, "stimulus": "exhaustive"} | check.reference.netlist.modules[0].name | a module's name must be a name made of letters, digits and _ that does not start with a digit (such as "sum" or "fa_3"), not "1".
            {"kind": 7}                                                                    | check.kind              | "kind" must be "truth_table", "vectors" or "reference", not 7.
            """)
    void reportsCheckProblems(String check, String path, String message) {
        LessonFormatException e = assertThrows(LessonFormatException.class, () -> LessonReader.read(doc(
                ", \"check\": " + check)));
        assertEquals(path, e.path());
        assertEquals(message, e.detail());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"module": "m"}                                                     | interface.ports        | "interface" needs "ports".
            {"module": "m", "ports": [{"name": "a", "dir": "up"}]}              | interface.ports[0].dir | port "a": "dir" must be "in" or "out", not "up".
            {"module": "m", "ports": [{"name": "a", "dir": 1}]}                 | interface.ports[0].dir | port "a": "dir" must be "in" or "out", not 1.
            {"module": "m", "ports": [{"name": "a", "dir": "in", "width": 0}]}  | interface.ports[0].width | port "a": "width" must be a whole number from 1 to 64, not 0.
            {"module": "m", "ports": [], "clock": 5}                            | interface.clock        | the clock must be a name made of letters, digits and _ that does not start with a digit (such as "sum"), not 5.
            {"module": "m", "ports": [], "clokc": "c"}                          | interface.clokc        | "interface" has an unknown member "clokc". Did you mean "clock"?
            """)
    void reportsInterfaceProblems(String iface, String path, String message) {
        String text = "{\"format\": \"darchan-lesson\", \"version\": 1, \"id\": \"t\", \"title\": \"T\", \"chapter\": 1,"
                + " \"goal\": \"g\", \"interface\": " + iface + ROWS + "}";
        LessonFormatException e = assertThrows(LessonFormatException.class, () -> LessonReader.read(text));
        assertEquals(path, e.path());
        assertEquals(message, e.detail());
    }

    @Test
    void modelRecordsCheckTheirArguments() {
        assertThrows(NullPointerException.class, () -> new Reference.FromLibrary(null, Optional.empty()));
        assertThrows(NullPointerException.class, () -> new Reference.Inline(null, Optional.empty()));
        assertThrows(NullPointerException.class, () -> new Check.Assignment("a", null));
        assertThrows(NullPointerException.class, () -> new Hint(Optional.empty(), Optional.empty(), Optional.empty(),
                null));
        assertThrows(NullPointerException.class, () -> new PartRules.Limit("NAND", null));
        assertThrows(NullPointerException.class, () -> new LessonInterface("m", List.of(), null));
    }
}
