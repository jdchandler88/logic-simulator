package com.darchan.netlist.validate;

import com.darchan.netlist.Diagnostic;
import com.darchan.netlist.DiagnosticCode;
import com.darchan.netlist.Module;
import com.darchan.netlist.Netlist;
import com.darchan.netlist.NetlistReader;
import com.darchan.netlist.Severity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** One test (at least) per diagnostic code: severity, code, location and the words a learner sees. */
class NetlistValidatorTest {

    private static final String HALF_ADDER = """
            {"name": "half_adder",
             "ports": [{"name": "a", "dir": "in"}, {"name": "b", "dir": "in"},
                       {"name": "sum", "dir": "out"}, {"name": "carry", "dir": "out"}],
             "instances": [{"name": "x1", "type": "XOR", "pins": {"in0": "a", "in1": "b", "out": "sum"}},
                           {"name": "a1", "type": "AND", "pins": {"in0": "a", "in1": "b", "out": "carry"}}]}""";

    static Netlist doc(String... modules) {
        return NetlistReader.read("{\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": ["
                + String.join(",", modules) + "]}");
    }

    /** a module {@code m} with the given ports, nets and instances (JSON array contents) */
    static String module(String ports, String nets, String instances) {
        return "{\"name\": \"m\", \"ports\": [" + ports + "], \"nets\": [" + nets + "], \"instances\": [" + instances
                + "]}";
    }

    static List<Diagnostic> diagnostics(Netlist n) {
        return NetlistValidator.validate(n).diagnostics();
    }

    /** the only diagnostic with this code; fails if there are none or several */
    static Diagnostic only(List<Diagnostic> ds, DiagnosticCode code) {
        List<Diagnostic> found = ds.stream().filter(d -> d.code() == code).toList();
        assertEquals(1, found.size(), () -> code + " expected once in:\n" + lines(ds));
        return found.get(0);
    }

    static void assertNone(List<Diagnostic> ds, DiagnosticCode code) {
        assertTrue(ds.stream().noneMatch(d -> d.code() == code), () -> code + " not expected in:\n" + lines(ds));
    }

    static String lines(List<Diagnostic> ds) {
        StringBuilder sb = new StringBuilder();
        ds.forEach(d -> sb.append(d).append('\n'));
        return sb.toString();
    }

    static void check(Diagnostic d, Severity severity, String location, String... words) {
        assertEquals(severity, d.severity(), d::toString);
        assertEquals(location, d.location().toString(), d::toString);
        for (String w : words) {
            assertTrue(d.message().contains(w), () -> "'" + w + "' missing from: " + d);
        }
    }

    @Test
    void aCorrectDesignHasNoFindings() {
        Netlist n = doc(HALF_ADDER, """
                {"name": "full_adder",
                 "ports": [{"name": "a", "dir": "in"}, {"name": "b", "dir": "in"}, {"name": "cin", "dir": "in"},
                           {"name": "sum", "dir": "out"}, {"name": "cout", "dir": "out"}],
                 "nets": [{"name": "s1"}, {"name": "c1"}, {"name": "c2"}],
                 "instances": [
                   {"name": "ha1", "type": "half_adder", "pins": {"a": "a", "b": "b", "sum": "s1", "carry": "c1"}},
                   {"name": "ha2", "type": "half_adder", "pins": {"a": "s1", "b": "cin", "sum": "sum", "carry": "c2"}},
                   {"name": "or1", "type": "OR", "pins": {"in0": "c1", "in1": "c2", "out": "cout"}}]}""")
                .withTop("full_adder");
        ValidationReport r = NetlistValidator.validate(n);
        assertEquals(List.of(), r.diagnostics(), r::toString);
        assertFalse(r.hasErrors());
        assertEquals("0 errors, 0 warnings, 0 notes", r.toString());
    }

    // ---- document level -------------------------------------------------------------------------------------

    @Test
    void nl010DuplicateModule() {
        List<Diagnostic> ds = diagnostics(doc(HALF_ADDER, HALF_ADDER, HALF_ADDER));
        check(only(ds, DiagnosticCode.NL010), Severity.ERROR, "half_adder", "defined more than once");
    }

    @Test
    void nl012ModuleNamedLikeAPrimitive() {
        List<Diagnostic> ds = diagnostics(doc("{\"name\": \"AND\"}"));
        check(only(ds, DiagnosticCode.NL012), Severity.ERROR, "AND", "name of a primitive");
    }

    @Test
    void nl014MissingTop() {
        Netlist n = doc(HALF_ADDER);
        check(only(NetlistValidator.validate(n, "half_addr").diagnostics(), DiagnosticCode.NL014), Severity.ERROR,
                "(document)", "no module \"half_addr\"", "Did you mean \"half_adder\"?", "Modules: half_adder.");
        check(only(NetlistValidator.validate(doc(), "x").diagnostics(), DiagnosticCode.NL014), Severity.ERROR,
                "(document)", "defines no modules");
        assertEquals(List.of(), NetlistValidator.validate(n, "half_adder").diagnostics());
        assertNone(NetlistValidator.validate(n.withTop("nope"), null).diagnostics(), DiagnosticCode.NL014);
        assertEquals(1, NetlistValidator.validate(n.withTop("nope")).errors().size());
    }

    @Test
    void nl015DirectRecursion() {
        List<Diagnostic> ds = diagnostics(doc("{\"name\": \"m\", \"instances\": [{\"name\": \"me\", \"type\": \"m\"}]}"));
        check(only(ds, DiagnosticCode.NL015), Severity.ERROR, "m/me", "contains an instance of itself (\"me\")",
                "infinitely large");
    }

    @Test
    void nl015IndirectRecursionIsReportedOnceWithItsChain() {
        List<Diagnostic> ds = diagnostics(doc(
                "{\"name\": \"a\", \"instances\": [{\"name\": \"ub\", \"type\": \"b\"}]}",
                "{\"name\": \"b\", \"instances\": [{\"name\": \"uc\", \"type\": \"c\"}, {\"name\": \"ok\", \"type\": \"d\"}]}",
                "{\"name\": \"c\", \"instances\": [{\"name\": \"ua\", \"type\": \"a\"}]}",
                "{\"name\": \"d\"}",
                "{\"name\": \"e\", \"instances\": [{\"name\": \"u1\", \"type\": \"a\"}, {\"name\": \"u2\", \"type\": \"c\"}]}"));
        check(only(ds, DiagnosticCode.NL015), Severity.ERROR, "a/ub", "a \u2192 b \u2192 c \u2192 a");
    }

    // ---- names ----------------------------------------------------------------------------------------------

    @Test
    void nl011DuplicateNames() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"a\", \"dir\": \"in\"}", "{\"name\": \"a\"}",
                "{\"name\": \"a\", \"type\": \"BUF\", \"pins\": {\"in\": \"a\", \"out\": \"a\"}}")));
        List<Diagnostic> dup = ds.stream().filter(d -> d.code() == DiagnosticCode.NL011).toList();
        assertEquals(2, dup.size(), () -> lines(ds));
        check(dup.get(0), Severity.ERROR, "m/a", "already the name of an input port");
    }

    @Test
    void nl011NetAfterNet() {
        List<Diagnostic> ds = diagnostics(doc(module("", "{\"name\": \"n\"}, {\"name\": \"n\", \"width\": 2}", "")));
        check(only(ds, DiagnosticCode.NL011), Severity.ERROR, "m/n", "already the name of a net");
    }

    @Test
    void nl012ReservedNames() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"X\", \"dir\": \"in\"}, {\"name\": \"Z\", \"dir\": \"inout\"}",
                "", "")));
        List<Diagnostic> reserved = ds.stream().filter(d -> d.code() == DiagnosticCode.NL012).toList();
        assertEquals(2, reserved.size());
        check(reserved.get(0), Severity.ERROR, "m/X", "X means \"unknown\"", "\"x\" or \"x_in\"");
        check(reserved.get(1), Severity.ERROR, "m/Z", "Z means \"not driven\"");
    }

    // ---- instances ------------------------------------------------------------------------------------------

    @Test
    void nl013UnknownTypeWithHints() {
        List<Diagnostic> ds = diagnostics(doc(HALF_ADDER, module("", "",
                "{\"name\": \"u1\", \"type\": \"half_addr\"}, {\"name\": \"u2\", \"type\": \"and\"},"
                        + " {\"name\": \"u3\", \"type\": \"teleporter\"}")));
        List<Diagnostic> unknown = ds.stream().filter(d -> d.code() == DiagnosticCode.NL013).toList();
        assertEquals(3, unknown.size(), () -> lines(ds));
        check(unknown.get(0), Severity.ERROR, "m/u1", "unknown part type \"half_addr\"", "Did you mean \"half_adder\"?");
        check(unknown.get(1), Severity.ERROR, "m/u2", "Did you mean \"AND\"? Primitive names are upper case.");
        check(unknown.get(2), Severity.ERROR, "m/u3", "a primitive (NOT, BUF, AND");
        assertFalse(unknown.get(2).message().contains("Did you mean"));
    }

    @Test
    void unknownTypesDoNotCauseFollowOnNoise() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"y\", \"dir\": \"out\"}",
                "", "{\"name\": \"u\", \"type\": \"mystery\", \"pins\": {\"p\": \"a\", \"q\": \"y\", \"r\": \"nope\"}}")));
        only(ds, DiagnosticCode.NL013);
        only(ds, DiagnosticCode.NL017);
        assertEquals(2, ds.size(), () -> lines(ds));
    }

    @Test
    void nl016UnknownPin() {
        List<Diagnostic> ds = diagnostics(doc(HALF_ADDER, module("{\"name\": \"a\", \"dir\": \"in\"}", "",
                "{\"name\": \"g\", \"type\": \"AND\", \"pins\": {\"in0\": \"a\", \"in1\": \"a\", \"in2\": \"a\"}},"
                        + "{\"name\": \"h\", \"type\": \"half_adder\", \"pins\": {\"a\": \"a\", \"b\": \"a\", \"cary\": \"a\"}}")));
        List<Diagnostic> unknown = ds.stream().filter(d -> d.code() == DiagnosticCode.NL016).toList();
        assertEquals(2, unknown.size(), () -> lines(ds));
        check(unknown.get(0), Severity.ERROR, "m/g.in2", "AND gate \"g\" has no pin \"in2\"", "in0, in1, out",
                "set the parameter \"inputs\"", "{\"inputs\": 3}");
        check(unknown.get(1), Severity.ERROR, "m/h.cary", "\"h\" (a half_adder) has no pin \"cary\"",
                "Did you mean \"carry\"?");
        assertFalse(unknown.get(0).message().contains("Did you mean"), unknown.get(0)::toString);
        // a pin number too large to be an input of any gate gets the usual hint, and no overflow
        List<Diagnostic> big = diagnostics(doc(module("{\"name\": \"a\", \"dir\": \"in\"}", "",
                "{\"name\": \"g\", \"type\": \"OR\", \"pins\": {\"in0\": \"a\", \"in1\": \"a\","
                        + " \"in99999999999\": \"a\", \"in64\": \"a\"}}")));
        List<Diagnostic> bigPins = big.stream().filter(d -> d.code() == DiagnosticCode.NL016).toList();
        assertEquals(2, bigPins.size(), () -> lines(big));
        assertFalse(bigPins.get(0).message().contains("For more inputs"));
        assertFalse(bigPins.get(1).message().contains("For more inputs"));
    }

    @Test
    void nl017UnknownNet() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"sum\", \"dir\": \"out\"}", "",
                "{\"name\": \"k\", \"type\": \"CONST\", \"params\": {\"value\": \"1\"}, \"pins\": {\"out\": \"sm\"}}")));
        check(only(ds, DiagnosticCode.NL017), Severity.ERROR, "m/k.out", "\"sm\" is not a port or net of module \"m\"",
                "Did you mean \"sum\"?", "under \"nets\"");
    }

    @Test
    void nl018BitOutOfRange() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"a\", \"dir\": \"in\", \"width\": 8}, {\"name\": \"c\", \"dir\": \"in\"}",
                "", "{\"name\": \"g\", \"type\": \"AND\", \"pins\": {\"in0\": \"a[8]\", \"in1\": \"c[1]\"}}")));
        List<Diagnostic> range = ds.stream().filter(d -> d.code() == DiagnosticCode.NL018).toList();
        assertEquals(2, range.size(), () -> lines(ds));
        check(range.get(0), Severity.ERROR, "m/g.in0", "\"a[8]\" is out of range", "bits 7 down to 0");
        check(range.get(1), Severity.ERROR, "m/g.in1", "\"c[1]\" is out of range", "only bit 0");
    }

    @Test
    void nl019WidthMismatchWithAdvice() {
        List<Diagnostic> ds = diagnostics(doc(HALF_ADDER, module(
                "{\"name\": \"x\", \"dir\": \"in\", \"width\": 8}, {\"name\": \"y\", \"dir\": \"out\", \"width\": 4}",
                "",
                "{\"name\": \"h\", \"type\": \"half_adder\", \"pins\": {\"a\": \"x\", \"b\": \"x[1:0]\"}},"
                        + "{\"name\": \"n\", \"type\": \"NOT\", \"params\": {\"width\": 4}, \"pins\": {\"in\": \"x[2:0]\", \"out\": \"y\"}}")));
        List<Diagnostic> w = ds.stream().filter(d -> d.code() == DiagnosticCode.NL019).toList();
        assertEquals(3, w.size(), () -> lines(ds));
        check(w.get(0), Severity.ERROR, "m/h.a", "port \"a\" of \"h\" (a half_adder) is 1 bit wide, but \"x\" is 8 bits",
                "Pick one bit, e.g. \"x[0]\"");
        check(w.get(1), Severity.ERROR, "m/h.b", "is 2 bits", "Connect a slice of 1 bit");
        check(w.get(2), Severity.ERROR, "m/n.in", "pin \"in\" of NOT gate \"n\" is 4 bits wide, but \"x[2:0]\" is 3 bits",
                "Use a wider net", "set the parameter \"width\"");
    }

    @Test
    void nl020BadParameters() {
        List<Diagnostic> ds = diagnostics(doc(HALF_ADDER, module("{\"name\": \"a\", \"dir\": \"in\"}", "",
                "{\"name\": \"g\", \"type\": \"AND\", \"params\": {\"widht\": 2}, \"pins\": {\"in0\": \"a\", \"in1\": \"a\"}},"
                        + "{\"name\": \"h\", \"type\": \"half_adder\", \"params\": {\"width\": 2}, \"pins\": {\"a\": \"a\", \"b\": \"a\"}}")));
        List<Diagnostic> p = ds.stream().filter(d -> d.code() == DiagnosticCode.NL020).toList();
        assertEquals(2, p.size(), () -> lines(ds));
        check(p.get(0), Severity.ERROR, "m/g.widht", "no parameter \"widht\"", "Did you mean \"width\"?");
        check(p.get(1), Severity.ERROR, "m/h.width", "modules take no parameters", "Remove \"width\"");
    }

    @Test
    void nl030UnconnectedInputs() {
        List<Diagnostic> ds = diagnostics(doc(HALF_ADDER, module(
                "{\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"y\", \"dir\": \"out\", \"width\": 4}", "",
                "{\"name\": \"g\", \"type\": \"OR\", \"pins\": {\"in0\": \"a\", \"out\": \"y[0]\"}},"
                        + "{\"name\": \"r\", \"type\": \"DFF\", \"pins\": {\"d\": \"a\", \"q\": \"y[1]\"}},"
                        + "{\"name\": \"e\", \"type\": \"DFF\", \"pins\": {\"d\": \"a\", \"clk\": \"a\", \"q\": \"y[2]\"}},"
                        + "{\"name\": \"h\", \"type\": \"half_adder\", \"pins\": {\"a\": \"a\", \"sum\": \"y[3]\"}}")));
        List<Diagnostic> u = ds.stream().filter(d -> d.code() == DiagnosticCode.NL030).toList();
        assertEquals(3, u.size(), () -> lines(ds)); // the optional DFF enable is not reported
        check(u.get(0), Severity.WARNING, "m/g.in1", "input \"in1\" of OR gate \"g\" is not connected",
                "reads as X (unknown).", "or to 0 or 1");
        check(u.get(1), Severity.WARNING, "m/r.clk", "the clock \"clk\" of D flip-flop \"r\" is not connected",
                "never loads");
        check(u.get(2), Severity.WARNING, "m/h.b", "reads as X (unknown) inside it");
    }

    // ---- nets -----------------------------------------------------------------------------------------------

    @Test
    void nl021SeveralDriversAreReportedAsOneRange() {
        List<Diagnostic> ds = diagnostics(doc(module(
                "{\"name\": \"a\", \"dir\": \"in\", \"width\": 4}, {\"name\": \"y\", \"dir\": \"out\", \"width\": 4}",
                "", "{\"name\": \"n1\", \"type\": \"NOT\", \"params\": {\"width\": 4}, \"pins\": {\"in\": \"a\", \"out\": \"y\"}},"
                        + "{\"name\": \"b1\", \"type\": \"BUF\", \"params\": {\"width\": 2}, \"pins\": {\"in\": \"a[1:0]\", \"out\": \"y[3:2]\"}}")));
        check(only(ds, DiagnosticCode.NL021), Severity.ERROR, "m/y[3:2]",
                "output port \"y[3:2]\" has 2 drivers: n1.out and b1.out", "TRISTATE");
    }

    @Test
    void nl021ListsAtMostFourDrivers() {
        StringBuilder inst = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            inst.append(i > 0 ? "," : "").append("{\"name\": \"k").append(i)
                    .append("\", \"type\": \"CONST\", \"params\": {\"value\": \"1\"}, \"pins\": {\"out\": \"y\"}}");
        }
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"y\", \"dir\": \"out\"}", "", inst.toString())));
        check(only(ds, DiagnosticCode.NL021), Severity.ERROR, "m/y", "has 6 drivers: k0.out, k1.out, k2.out and 3 more");
    }

    @Test
    void tristateDriversMayShareANet() {
        List<Diagnostic> ds = diagnostics(doc(module(
                "{\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"b\", \"dir\": \"in\"}, {\"name\": \"s\", \"dir\": \"in\"},"
                        + "{\"name\": \"bus\", \"dir\": \"inout\"}",
                "{\"name\": \"ns\"}",
                "{\"name\": \"i\", \"type\": \"NOT\", \"pins\": {\"in\": \"s\", \"out\": \"ns\"}},"
                        + "{\"name\": \"t1\", \"type\": \"TRISTATE\", \"pins\": {\"in\": \"a\", \"en\": \"s\", \"out\": \"bus\"}},"
                        + "{\"name\": \"t2\", \"type\": \"TRISTATE\", \"pins\": {\"in\": \"b\", \"en\": \"ns\", \"out\": \"bus\"}}")));
        assertEquals(List.of(), ds, () -> lines(ds));
    }

    @Test
    void submodulesWhoseOutputsAreTristateMayShareANetButOrdinaryOnesMayNot() {
        String driver = """
                {"name": "driver", "ports": [{"name": "d", "dir": "in"}, {"name": "en", "dir": "in"},
                  {"name": "q", "dir": "out"}],
                 "instances": [{"name": "t", "type": "TRISTATE", "pins": {"in": "d", "en": "en", "out": "q"}}]}""";
        String top = """
                {"name": "top", "ports": [{"name": "a", "dir": "in"}, {"name": "e1", "dir": "in"},
                  {"name": "e2", "dir": "in"}, {"name": "y", "dir": "out"}, {"name": "z", "dir": "out"}],
                 "instances": [
                   {"name": "u1", "type": "driver", "pins": {"d": "a", "en": "e1", "q": "y"}},
                   {"name": "u2", "type": "driver", "pins": {"d": "a", "en": "e2", "q": "y"}},
                   {"name": "h1", "type": "half_adder", "pins": {"a": "a", "b": "a", "sum": "z"}},
                   {"name": "h2", "type": "half_adder", "pins": {"a": "a", "b": "a", "sum": "z"}}]}""";
        List<Diagnostic> ds = diagnostics(doc(HALF_ADDER, driver, top));
        check(only(ds, DiagnosticCode.NL021), Severity.ERROR, "top/z", "h1.sum and h2.sum");
    }

    @Test
    void nl022InputDrivenFromInside() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"a\", \"dir\": \"in\", \"width\": 2}", "",
                "{\"name\": \"k\", \"type\": \"CONST\", \"params\": {\"value\": \"1\"}, \"pins\": {\"out\": \"a[1]\"}}")));
        check(only(ds, DiagnosticCode.NL022), Severity.ERROR, "m/a[1]",
                "input port \"a[1]\" is driven from inside the module by k.out", "\"dir\" to \"out\"");
        assertNone(ds, DiagnosticCode.NL021);
    }

    @Test
    void nl023OutputConnectedToAConstant() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"a\", \"dir\": \"in\", \"width\": 2}", "",
                "{\"name\": \"n\", \"type\": \"NOT\", \"params\": {\"width\": 2}, \"pins\": {\"in\": \"a\", \"out\": \"0b00\"}}")));
        check(only(ds, DiagnosticCode.NL023), Severity.ERROR, "m/n.out",
                "output \"out\" of NOT gate \"n\" is connected to a constant in \"0b00\"", "CONST");
    }

    @Test
    void nl023InoutPinConnectedToAConstant() {
        String sub = "{\"name\": \"s\", \"ports\": [{\"name\": \"io\", \"dir\": \"inout\"}]}";
        List<Diagnostic> ds = diagnostics(doc(sub, module("", "",
                "{\"name\": \"u\", \"type\": \"s\", \"pins\": {\"io\": \"1\"}}")));
        check(only(ds, DiagnosticCode.NL023), Severity.ERROR, "m/u.io", "inout \"io\" of \"u\" (a s)");
    }

    @Test
    void nl031ReadButNeverDriven() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"y\", \"dir\": \"out\"}", "{\"name\": \"n\", \"width\": 2}",
                "{\"name\": \"g\", \"type\": \"AND\", \"pins\": {\"in0\": \"n[0]\", \"in1\": \"n[1]\", \"out\": \"y\"}}")));
        // bits read by different pins are separate findings, each naming its reader
        List<Diagnostic> f = ds.stream().filter(d -> d.code() == DiagnosticCode.NL031).toList();
        assertEquals(2, f.size(), () -> lines(ds));
        check(f.get(0), Severity.WARNING, "m/n[0]", "net \"n[0]\" is read by g.in0 but nothing drives it",
                "reads as X");
        check(f.get(1), Severity.WARNING, "m/n[1]", "is read by g.in1");
    }

    @Test
    void nl031SplitsRangesWithDifferentReaders() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"y\", \"dir\": \"out\", \"width\": 3}",
                "{\"name\": \"n\", \"width\": 4}",
                "{\"name\": \"b\", \"type\": \"BUF\", \"params\": {\"width\": 3}, \"pins\": {\"in\": \"n[3:1]\", \"out\": \"y\"}}")));
        List<Diagnostic> f = ds.stream().filter(d -> d.code() == DiagnosticCode.NL031).toList();
        assertEquals(3, f.size(), () -> lines(ds));
        check(f.get(0), Severity.WARNING, "m/n[1]", "net \"n[1]\" is read by b.in[0]");
        check(only(ds, DiagnosticCode.NL040), Severity.INFO, "m/n[0]", "net \"n[0]\" is not connected to anything");
    }

    @Test
    void nl032OutputNeverDriven() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"y\", \"dir\": \"out\", \"width\": 8}", "", "")));
        check(only(ds, DiagnosticCode.NL032), Severity.WARNING, "m/y[7:0]",
                "output port \"y\" is never driven, so it reads as Z");
    }

    @Test
    void nl033GateAndTristateOnOneNet() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"y\", \"dir\": \"out\"}",
                "", "{\"name\": \"t\", \"type\": \"TRISTATE\", \"pins\": {\"in\": \"a\", \"en\": \"a\", \"out\": \"y\"}},"
                        + "{\"name\": \"b\", \"type\": \"BUF\", \"pins\": {\"in\": \"a\", \"out\": \"y\"}}")));
        check(only(ds, DiagnosticCode.NL033), Severity.WARNING, "m/y", "driven by t.out and b.out", "TRISTATE buffers");
        assertNone(ds, DiagnosticCode.NL021);
    }

    @Test
    void nl033InoutPortDrivenByAGate() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"io\", \"dir\": \"inout\"}",
                "", "{\"name\": \"b\", \"type\": \"BUF\", \"pins\": {\"in\": \"a\", \"out\": \"io\"}}")));
        check(only(ds, DiagnosticCode.NL033), Severity.WARNING, "m/io", "inout port \"io\" is driven by the outside and b.out");
    }

    @Test
    void nl040UnusedNetsAndInputs() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"b\", \"dir\": \"in\"}",
                "{\"name\": \"n\"}, {\"name\": \"lonely\"}",
                "{\"name\": \"g\", \"type\": \"NOT\", \"pins\": {\"in\": \"a\", \"out\": \"n\"}}")));
        List<Diagnostic> u = ds.stream().filter(d -> d.code() == DiagnosticCode.NL040).toList();
        assertEquals(3, u.size(), () -> lines(ds));
        check(u.get(0), Severity.INFO, "m/b", "input port \"b\" is not used");
        check(u.get(1), Severity.INFO, "m/n", "net \"n\" is driven by g.out but nothing reads it");
        check(u.get(2), Severity.INFO, "m/lonely", "net \"lonely\" is not connected to anything");
        assertFalse(NetlistValidator.validate(doc(module("{\"name\": \"b\", \"dir\": \"in\"}", "", ""))).hasErrors());
    }

    // ---- structure ------------------------------------------------------------------------------------------

    @Test
    void nl034SrLatchLoopWithItsPath() {
        List<Diagnostic> ds = diagnostics(doc(module(
                "{\"name\": \"s\", \"dir\": \"in\"}, {\"name\": \"r\", \"dir\": \"in\"}, {\"name\": \"q\", \"dir\": \"out\"}",
                "{\"name\": \"qn\"}",
                "{\"name\": \"nor1\", \"type\": \"NOR\", \"pins\": {\"in0\": \"r\", \"in1\": \"qn\", \"out\": \"q\"}},"
                        + "{\"name\": \"nor2\", \"type\": \"NOR\", \"pins\": {\"in0\": \"s\", \"in1\": \"q\", \"out\": \"qn\"}}")));
        Diagnostic d = only(ds, DiagnosticCode.NL034);
        check(d, Severity.WARNING, "m/q", "combinational loop: q \u2192 nor2 \u2192 qn \u2192 nor1 \u2192 q",
                "latches");
        assertFalse(NetlistValidator.validate(doc(module("{\"name\": \"s\", \"dir\": \"in\"}, {\"name\": \"r\", \"dir\": \"in\"},"
                        + "{\"name\": \"q\", \"dir\": \"out\"}", "{\"name\": \"qn\"}",
                "{\"name\": \"nor1\", \"type\": \"NOR\", \"pins\": {\"in0\": \"r\", \"in1\": \"qn\", \"out\": \"q\"}},"
                        + "{\"name\": \"nor2\", \"type\": \"NOR\", \"pins\": {\"in0\": \"s\", \"in1\": \"q\", \"out\": \"qn\"}}"))).hasErrors());
    }

    @Test
    void nl034SelfLoopAndBusLoopsAreSummarised() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"y\", \"dir\": \"out\", \"width\": 4}", "",
                "{\"name\": \"inv\", \"type\": \"NOT\", \"params\": {\"width\": 4}, \"pins\": {\"in\": \"y\", \"out\": \"y\"}}")));
        Diagnostic d = only(ds, DiagnosticCode.NL034);
        check(d, Severity.WARNING, "m/y[0]", "y[0] \u2192 inv \u2192 y[0]", "The same loop exists on 3 other bits.");
        List<Diagnostic> one = diagnostics(doc(module("{\"name\": \"y\", \"dir\": \"out\", \"width\": 2}", "",
                "{\"name\": \"inv\", \"type\": \"NOT\", \"params\": {\"width\": 2}, \"pins\": {\"in\": \"y\", \"out\": \"y\"}}")));
        check(only(one, DiagnosticCode.NL034), Severity.WARNING, "m/y[0]", "on 1 other bit.");
    }

    @Test
    void nl034LoopThroughASubmoduleIsFoundInTheParent() {
        Netlist n = doc(HALF_ADDER, module("{\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"y\", \"dir\": \"out\"}", "",
                "{\"name\": \"h\", \"type\": \"half_adder\", \"pins\": {\"a\": \"a\", \"b\": \"y\", \"sum\": \"y\"}}"));
        Diagnostic d = only(diagnostics(n), DiagnosticCode.NL034);
        check(d, Severity.WARNING, "m/y", "y \u2192 h \u2192 y");
        assertEquals(1, diagnostics(n).size(), () -> lines(diagnostics(n))); // carry unconnected: fine
    }

    @Test
    void longChainsDoNotOverflowTheStack() {
        int n = 20_000;
        StringBuilder nets = new StringBuilder();
        StringBuilder inst = new StringBuilder();
        for (int i = 0; i < n; i++) {
            nets.append(i > 0 ? ", " : "").append("{\"name\": \"w").append(i).append("\"}");
            inst.append(i > 0 ? ", " : "").append("{\"name\": \"b").append(i).append("\", \"type\": \"BUF\", \"pins\": {\"in\": \"")
                    .append(i == 0 ? "w" + (n - 1) : "w" + (i - 1)).append("\", \"out\": \"w").append(i).append("\"}}");
        }
        List<Diagnostic> ds = diagnostics(doc(module("", nets.toString(), inst.toString())));
        Diagnostic d = only(ds, DiagnosticCode.NL034); // one ring of 20,000 buffers
        check(d, Severity.WARNING, "m/w0", "loop: w0 \u2192 b1 \u2192 w1 \u2192 b2 \u2192 w2 \u2192 b3 \u2192 w3"
                + " \u2192 b4 \u2192 w4 \u2192 b5 \u2192 w5 \u2192 b6 \u2192 \u2026 (20000 parts in all) \u2192 w19999"
                + " \u2192 b0 \u2192 w0 (nets");
        assertTrue(d.message().length() < 600, d::toString);
    }

    @Test
    void flipFlopsAndTristateEnablesBreakOrMakeLoops() {
        // a toggle flip-flop: the loop passes a DFF, so it is not combinational
        List<Diagnostic> t = diagnostics(doc(module("{\"name\": \"clk\", \"dir\": \"in\"}, {\"name\": \"q\", \"dir\": \"out\"}",
                "{\"name\": \"nq\"}",
                "{\"name\": \"r\", \"type\": \"DFF\", \"pins\": {\"d\": \"nq\", \"clk\": \"clk\", \"q\": \"q\"}},"
                        + "{\"name\": \"i\", \"type\": \"NOT\", \"pins\": {\"in\": \"q\", \"out\": \"nq\"}}")));
        assertEquals(List.of(), t, () -> lines(t));
        // a tri-state buffer whose output feeds its own enable
        List<Diagnostic> e = diagnostics(doc(module("{\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"y\", \"dir\": \"out\"}", "",
                "{\"name\": \"t\", \"type\": \"TRISTATE\", \"pins\": {\"in\": \"a\", \"en\": \"y\", \"out\": \"y\"}}")));
        check(only(e, DiagnosticCode.NL034), Severity.WARNING, "m/y", "y \u2192 t \u2192 y");
    }

    @Test
    void nl041ClockThroughLogic() {
        String reg = """
                {"name": "reg", "ports": [{"name": "d", "dir": "in"}, {"name": "clk", "dir": "in"},
                  {"name": "q", "dir": "out"}],
                 "instances": [{"name": "ff", "type": "DFF", "pins": {"d": "d", "clk": "clk", "q": "q"}}]}""";
        String top = """
                {"name": "top", "ports": [{"name": "d", "dir": "in"}, {"name": "clk", "dir": "in"},
                  {"name": "en", "dir": "in"}, {"name": "q", "dir": "out", "width": 2}],
                 "nets": [{"name": "gclk"}],
                 "instances": [
                   {"name": "g", "type": "AND", "pins": {"in0": "clk", "in1": "en", "out": "gclk"}},
                   {"name": "f", "type": "DFF", "pins": {"d": "d", "clk": "gclk", "q": "q[0]"}},
                   {"name": "u", "type": "reg", "pins": {"d": "d", "clk": "gclk", "q": "q[1]"}}]}""";
        List<Diagnostic> ds = diagnostics(doc(reg, top));
        check(only(ds, DiagnosticCode.NL041), Severity.INFO, "top/gclk", "the clock f.clk and u.clk comes from \"gclk\"",
                "driven by g.out", "write enable");
        assertFalse(NetlistValidator.validate(doc(reg, top)).hasErrors());
    }

    @Test
    void clockOnABusBitIsLocatedByBit() {
        List<Diagnostic> ds = diagnostics(doc(module("{\"name\": \"a\", \"dir\": \"in\"}, {\"name\": \"q\", \"dir\": \"out\"}",
                "{\"name\": \"c\", \"width\": 2}",
                "{\"name\": \"n\", \"type\": \"NOT\", \"params\": {\"width\": 2}, \"pins\": {\"in\": \"{a, a}\", \"out\": \"c\"}},"
                        + "{\"name\": \"f\", \"type\": \"DFF\", \"pins\": {\"d\": \"a\", \"clk\": \"c[1]\", \"q\": \"q\"}}")));
        check(only(ds, DiagnosticCode.NL041), Severity.INFO, "m/c[1]", "from \"c[1]\"");
    }

    // ---- report ---------------------------------------------------------------------------------------------

    @Test
    void reportCountsAndFormats() {
        ValidationReport r = NetlistValidator.validate(doc(module("{\"name\": \"y\", \"dir\": \"out\"}, {\"name\": \"b\", \"dir\": \"in\"}",
                "", "{\"name\": \"u\", \"type\": \"nope\"}")));
        assertTrue(r.hasErrors());
        assertEquals(1, r.errors().size());
        assertEquals(1, r.warnings().size());
        assertEquals(1, r.infos().size());
        assertEquals("1 error, 1 warning, 1 note", r.summary());
        assertTrue(r.toString().startsWith("error NL013 m/u: unknown part type"), r::toString);
        assertTrue(r.toString().endsWith("\n1 error, 1 warning, 1 note"), r::toString);
    }

    @Test
    void duplicateModuleDefinitionsAreCheckedToo() {
        Netlist n = doc(HALF_ADDER, "{\"name\": \"half_adder\", \"instances\": [{\"name\": \"u\", \"type\": \"nope\"}]}");
        List<Diagnostic> ds = diagnostics(n);
        only(ds, DiagnosticCode.NL010);
        only(ds, DiagnosticCode.NL013);
    }

    @Test
    void everyCodeHasASeverityAndTitle() {
        for (DiagnosticCode c : DiagnosticCode.values()) {
            assertNotNull(c.severity());
            assertFalse(c.title().isEmpty());
        }
        assertEquals(Severity.INFO, DiagnosticCode.NL040.severity());
    }

    @Test
    void anEmptyModuleIsFine() {
        assertEquals(List.of(), diagnostics(new Netlist(List.of(new Module("m", List.of(), List.of(), List.of())), "m")));
    }
}
