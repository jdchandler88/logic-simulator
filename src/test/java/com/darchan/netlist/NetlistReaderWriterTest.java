package com.darchan.netlist;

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

class NetlistReaderWriterTest {

    /** the full adder of docs/NETLIST_FORMAT.md, in canonical layout, with meta everywhere it may appear */
    static final String FULL_ADDER = """
            {
              "format": "darchan-netlist",
              "version": 1,
              "top": "full_adder",
              "meta": {"author": "lesson 3", "tags": ["arith", 1, 2.50, null, true]},
              "modules": [
                {
                  "name": "half_adder",
                  "ports": [
                    {"name": "a", "dir": "in"},
                    {"name": "b", "dir": "in"},
                    {"name": "sum", "dir": "out"},
                    {"name": "carry", "dir": "out"}
                  ],
                  "instances": [
                    {"name": "x", "type": "XOR", "pins": {"in0": "a", "in1": "b", "out": "sum"}},
                    {"name": "n", "type": "AND", "pins": {"in0": "a", "in1": "b", "out": "carry"}}
                  ]
                },
                {
                  "name": "full_adder",
                  "meta": {"doc": "sum = a ^ b ^ cin", "layout": {"w": 120, "h": 80.5}},
                  "ports": [
                    {"name": "a", "dir": "in", "meta": {"x": 0, "y": 10}},
                    {"name": "b", "dir": "in"},
                    {"name": "cin", "dir": "in"},
                    {"name": "sum", "dir": "out"},
                    {"name": "cout", "dir": "out"}
                  ],
                  "nets": [
                    {"name": "s1"},
                    {"name": "c", "width": 2, "meta": {"color": "red"}}
                  ],
                  "instances": [
                    {"name": "ha1", "type": "half_adder", "pins": {"a": "a", "b": "b", "sum": "s1", "carry": "c[0]"}, "meta": {"x": 40, "y": 20}},
                    {"name": "ha2", "type": "half_adder", "pins": {"a": "s1", "b": "cin", "sum": "sum", "carry": "c[1]"}},
                    {"name": "or1", "type": "OR", "params": {"inputs": 2, "width": 1}, "pins": {"in0": "c[1]", "in1": "c[0]", "out": "cout"}}
                  ]
                }
              ]
            }
            """;

    @Test
    void readsTheModel() {
        Netlist n = NetlistReader.read(FULL_ADDER);
        assertEquals(1, n.version());
        assertEquals(Optional.of("full_adder"), n.top());
        assertEquals(2, n.modules().size());
        Module fa = n.module("full_adder").orElseThrow();
        assertEquals(new Port("cin", Direction.IN, 1), fa.port("cin").orElseThrow());
        assertEquals(2, fa.net("c").orElseThrow().width());
        assertEquals(Optional.of(2), fa.widthOf("c"));
        assertEquals(Optional.of(1), fa.widthOf("sum"));
        assertEquals(Optional.empty(), fa.widthOf("nope"));
        Instance or1 = fa.instance("or1").orElseThrow();
        assertEquals(Optional.of(Primitive.OR), or1.primitive());
        assertEquals(Optional.of(Param.of("inputs", 2)), or1.param("inputs"));
        assertEquals(Signal.Ref.bit("c", 1), or1.connection("in0").orElseThrow().signal());
        assertEquals(Optional.empty(), or1.connection("in2"));
        assertEquals(Optional.empty(), fa.instance("ha1").orElseThrow().primitive());
        assertEquals(List.of("half_adder", "OR"), List.copyOf(fa.partTypes()));
        assertEquals("red", ((JsonValue.Str) fa.net("c").orElseThrow().meta().get("color").orElseThrow()).value());
        assertEquals(Optional.empty(), n.module("nope"));
        assertEquals(Optional.empty(), fa.port("nope"));
        assertEquals(Optional.empty(), fa.instance("nope"));
    }

    @Test
    void writingIsCanonicalAndRoundTripsExactly() {
        Netlist n = NetlistReader.read(FULL_ADDER);
        String written = NetlistWriter.write(n);
        assertEquals(FULL_ADDER, written);
        assertEquals(n, NetlistReader.read(written));
    }

    @Test
    void nonCanonicalInputIsNormalisedWithoutLosingAnything() {
        String messy = """
                {"modules":[{"instances":[{"pins":{"out":"y","in":" { a[0] , 0b0_1 } "},"type":"BUF",
                "params":{"width":3},"name":"u", "meta": {"z": 1e3, "a": [ ]}}],"name":"m",
                "ports":[{"width":1,"dir":"out","name":"y"},{"name":"a","dir":"in","width":4}]}],
                "version":1,"format":"darchan-netlist"}""";
        Netlist n = NetlistReader.read(messy);
        String canonical = NetlistWriter.write(n);
        assertEquals("""
                {
                  "format": "darchan-netlist",
                  "version": 1,
                  "modules": [
                    {
                      "name": "m",
                      "ports": [
                        {"name": "y", "dir": "out"},
                        {"name": "a", "dir": "in", "width": 4}
                      ],
                      "instances": [
                        {"name": "u", "type": "BUF", "params": {"width": 3}, "pins": {"out": "y", "in": "{a[0], 0b01}"}, "meta": {"z": 1e3, "a": []}}
                      ]
                    }
                  ]
                }
                """, canonical);
        assertEquals(n, NetlistReader.read(canonical));
    }

    @Test
    void writesAnEmptyDocument() {
        Netlist empty = new Netlist(List.of(), null);
        assertEquals("""
                {
                  "format": "darchan-netlist",
                  "version": 1,
                  "modules": []
                }
                """, NetlistWriter.write(empty));
        assertEquals(empty, NetlistReader.read(NetlistWriter.write(empty)));
    }

    @Test
    void readsAndWritesFiles(@TempDir Path dir) {
        Path file = dir.resolve("fa.json");
        NetlistWriter.write(NetlistReader.read(FULL_ADDER), file);
        assertEquals(NetlistReader.read(FULL_ADDER), NetlistReader.read(file));
        UncheckedIOException e = assertThrows(UncheckedIOException.class,
                () -> NetlistReader.read(dir.resolve("missing.json")));
        assertTrue(e.getMessage().contains("missing.json"));
        assertThrows(UncheckedIOException.class,
                () -> NetlistWriter.write(NetlistReader.read(FULL_ADDER), dir.resolve("no/such/dir.json")));
    }

    @Test
    void readsAFileWithAByteOrderMark(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("bom.json");
        Files.writeString(file, "\uFEFF" + FULL_ADDER);
        assertEquals(NetlistReader.read(FULL_ADDER), NetlistReader.read(file));
    }

    private static final String HEAD = "{\"format\": \"darchan-netlist\", \"version\": 1, ";

    private static String doc(String modules) {
        return HEAD + "\"modules\": [" + modules + "]}";
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // code | json path | message fragment | document
            "NL001|line 1, column 2|not valid JSON|{",
            "NL002|(document)|must be a JSON object|[]",
            "NL002|format|needs \"format\"|{\"version\": 1}",
            "NL003|format|this file says \"netlist\"|{\"format\": \"netlist\"}",
            "NL003|format|this file says 3|{\"format\": 3}",
            "NL002|version|needs a format version|{\"format\": \"darchan-netlist\"}",
            "NL002|version|whole number, not \"1\"|{\"format\": \"darchan-netlist\", \"version\": \"1\"}",
            "NL002|version|whole number, not 1.5|{\"format\": \"darchan-netlist\", \"version\": 1.5}",
            "NL003|version|version 2, but this program reads version 1|{\"format\": \"darchan-netlist\", \"version\": 2}",
            "NL002|modules|needs \"modules\"|{\"format\": \"darchan-netlist\", \"version\": 1}",
            "NL002|moduls|Did you mean \"modules\"|{\"format\": \"darchan-netlist\", \"version\": 1, \"moduls\": []}",
            "NL002|colour|put anything else in \"meta\"|{\"format\": \"darchan-netlist\", \"version\": 1, \"colour\": 1, \"modules\": []}",
            "NL002|top|must be a name|{\"format\": \"darchan-netlist\", \"version\": 1, \"top\": \"9x\", \"modules\": []}",
            "NL002|modules|must be a JSON array|{\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": {}}",
            "NL002|meta|must be a JSON object|{\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": [], \"meta\": []}",
    })
    void rejectsMalformedDocuments(String code, String location, String message, String text) {
        assertFormatError(code, location, message, text);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "modules[0]|must be a JSON object { ... }, not 1.|1",
            "modules[0].name|a module needs \"name\"|{}",
            "modules[0].name|not \"a b\"|{\"name\": \"a b\"}",
            "modules[0].name|not 3|{\"name\": 3}",
            "modules[0].port|Did you mean \"ports\"|{\"name\": \"m\", \"port\": []}",
            "modules[0].ports|must be a JSON array|{\"name\": \"m\", \"ports\": {}}",
            "modules[0].ports[0]|must be a JSON object|{\"name\": \"m\", \"ports\": [\"a\"]}",
            "modules[0].ports[0].name|a port of module \"m\" needs \"name\"|{\"name\": \"m\", \"ports\": [{}]}",
            "modules[0].ports[0].dir|port \"a\" of module \"m\" needs \"dir\"|{\"name\": \"m\", \"ports\": [{\"name\": \"a\"}]}",
            "modules[0].ports[0].dir|must be \"in\", \"out\" or \"inout\", not \"input\"|{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"input\"}]}",
            "modules[0].ports[0].dir|not 1|{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": 1}]}",
            "modules[0].ports[0].width|from 1 to 64, not 0|{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\", \"width\": 0}]}",
            "modules[0].ports[0].width|not 65|{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\", \"width\": 65}]}",
            "modules[0].ports[0].width|not \"8\"|{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\", \"width\": \"8\"}]}",
            "modules[0].ports[0].direction|unknown member \"direction\". Allowed: dir, meta, name, width|{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"direction\": \"in\"}]}",
            "modules[0].ports[0].meta|must be a JSON object|{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\", \"meta\": 1}]}",
            "modules[0].nets[0].width|not 1.5|{\"name\": \"m\", \"nets\": [{\"name\": \"n\", \"width\": 1.5}]}",
            "modules[0].nets[0].name|a net of module \"m\" needs \"name\"|{\"name\": \"m\", \"nets\": [{\"width\": 2}]}",
            "modules[0].nets[0].dir|net \"n\" of module \"m\" has an unknown member \"dir\"|{\"name\": \"m\", \"nets\": [{\"name\": \"n\", \"dir\": \"in\"}]}",
            "modules[0].instances[0].type|instance \"u\" in module \"m\" needs \"type\"|{\"name\": \"m\", \"instances\": [{\"name\": \"u\"}]}",
            "modules[0].instances[0].type|not \"and gate\"|{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"and gate\"}]}",
            "modules[0].instances[0].params|must be a JSON object|{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"AND\", \"params\": []}]}",
            "modules[0].instances[0].params.width|must be a number or a string, not true|{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"AND\", \"params\": {\"width\": true}}]}",
            "modules[0].instances[0].params.2x|a parameter name|{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"AND\", \"params\": {\"2x\": 1}}]}",
            "modules[0].instances[0].pins.in0|must be connected with a string|{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"AND\", \"pins\": {\"in0\": 1}}]}",
            "modules[0].instances[0].pins.in0|cannot read \"a[1:3]\" (at character 7)|{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"AND\", \"pins\": {\"in0\": \"a[1:3]\"}}]}",
            "modules[0].instances[0].pins.in 0|a pin name|{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"AND\", \"pins\": {\"in 0\": \"a\"}}]}",
            "modules[0].instances[0].pin|Did you mean \"pins\"|{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"AND\", \"pin\": {}}]}",
            "modules[0].instances[0]|must be a JSON object|{\"name\": \"m\", \"instances\": [[]]}",
    })
    void rejectsMalformedModules(String location, String message, String module) {
        assertFormatError("NL002", location, message, doc(module));
    }

    private static void assertFormatError(String code, String location, String message, String text) {
        NetlistFormatException e = assertThrows(NetlistFormatException.class, () -> NetlistReader.read(text));
        Diagnostic d = e.diagnostic();
        assertEquals(code, d.code().name(), d::toString);
        assertEquals(Severity.ERROR, d.severity());
        assertEquals(location, d.location().toString(), d::toString);
        assertTrue(d.message().contains(message), d::toString);
        assertTrue(e.getMessage().startsWith(location + ": "), e.getMessage());
    }

    @Test
    void metaMayHoldAnything() {
        Netlist n = NetlistReader.read(HEAD + "\"modules\": [], \"meta\": {\"unknown\": {\"deep\": [[{}]]}, "
                + "\"name\": \"x\"}}");
        assertEquals(List.of("unknown", "name"), n.meta().keys());
    }

    @Test
    void withTopAndWithLibrary() {
        Netlist n = NetlistReader.read(FULL_ADDER);
        assertEquals(Optional.of("half_adder"), n.withTop("half_adder").top());
        assertEquals(Optional.empty(), n.withTop(null).top());

        Module ha = n.module("half_adder").orElseThrow();
        Module fa = n.module("full_adder").orElseThrow();
        Netlist student = new Netlist(List.of(fa), "full_adder");
        Netlist library = new Netlist(List.of(ha, fa), null);
        Netlist merged = student.withLibrary(library);
        assertEquals(List.of(fa, ha), merged.modules());
        assertEquals(Optional.of("full_adder"), merged.top());

        Module otherHa = new Module("half_adder", List.of(), List.of(), List.of());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new Netlist(List.of(otherHa), null).withLibrary(library));
        assertTrue(e.getMessage().contains("half_adder"));
    }

    @Test
    void modelRecordsHaveDefaults() {
        assertEquals(JsonValue.Obj.EMPTY, new Port("a", Direction.IN, 1, null).meta());
        assertEquals(JsonValue.Obj.EMPTY, new Net("a", 1, null).meta());
        assertEquals(JsonValue.Obj.EMPTY, new Instance("u", "AND", List.of(), List.of(), null).meta());
        assertEquals(JsonValue.Obj.EMPTY, new Module("m", List.of(), List.of(), List.of(), null).meta());
        assertEquals(JsonValue.Obj.EMPTY, new Netlist(1, List.of(), Optional.empty(), null).meta());
        assertEquals(Connection.of("a", "b[1]"), new Connection("a", Signal.Ref.bit("b", 1)));
        assertEquals(Param.of("init", "0b01"), new Param("init", new JsonValue.Str("0b01")));
        assertThrows(IllegalArgumentException.class, () -> new Param("x", JsonValue.Null.INSTANCE));
        assertEquals("inout", Direction.INOUT.toString());
        assertEquals(Optional.empty(), Direction.fromJson("IN"));
    }
}
