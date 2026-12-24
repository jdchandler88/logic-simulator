package project;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** {@code App netlist ...}: exit codes and messages, in the style of {@link AppTest}. */
class NetlistCommandTest {

    static final Path LIB = Path.of("src/main/resources/netlist/lib");

    @TempDir
    Path dir;

    private String out;
    private String err;

    private int run(String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = App.run(args, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8));
        out = o.toString(StandardCharsets.UTF_8);
        err = e.toString(StandardCharsets.UTF_8);
        return code;
    }

    private Path file(String name, String text) throws IOException {
        Path p = dir.resolve(name);
        Files.writeString(p, text);
        return p;
    }

    private static String doc(String top, String... modules) {
        return "{\"format\": \"darchan-netlist\", \"version\": 1, " + (top == null ? "" : "\"top\": \"" + top + "\", ")
                + "\"modules\": [" + String.join(",", modules) + "]}";
    }

    static final String BROKEN = """
            {"name": "m", "ports": [{"name": "a", "dir": "in"}, {"name": "y", "dir": "out"}],
             "instances": [{"name": "g", "type": "ANDD", "pins": {"in0": "a", "out": "y"}}]}""";

    static final String WARNS = """
            {"name": "w", "ports": [{"name": "a", "dir": "in"}, {"name": "y", "dir": "out", "width": 2}],
             "instances": [{"name": "g", "type": "NOT", "pins": {"in": "a", "out": "y[0]"}}]}""";

    @Test
    void validateLibraryFilesExitsZero() {
        assertEquals(App.OK, run("netlist", "validate", LIB.resolve("arith.json").toString()), err);
        assertEquals("0 errors, 0 warnings, 0 notes\n", out);
        assertEquals(App.OK, run("netlist", "validate", LIB.resolve("alu8080.json").toString()));
        assertTrue(out.contains("info NL040 alu8080/carry[2:0]"), out);
        assertTrue(out.endsWith("0 errors, 0 warnings, 2 notes\n"), out);
        assertEquals(App.OK, run("netlist", "validate", LIB.resolve("storage.json").toString(), "--top",
                "register8"));
    }

    @Test
    void validateErrorsExitOne() throws IOException {
        Path f = file("broken.json", doc(null, BROKEN));
        assertEquals(App.FAILED, run("netlist", "validate", f.toString()));
        assertTrue(out.startsWith("error NL013 m/g: unknown part type \"ANDD\" for \"g\". Did you mean \"AND\"?"), out);
        assertTrue(out.endsWith("1 error, 0 warnings, 0 notes\n"), out);
        assertEquals("", err);
    }

    @Test
    void warningsAloneExitZero() throws IOException {
        Path f = file("warns.json", doc("w", WARNS));
        assertEquals(App.OK, run("netlist", "validate", f.toString()));
        assertTrue(out.contains("warning NL032 w/y[1]"), out);
        assertTrue(out.endsWith("0 errors, 1 warning, 0 notes\n"), out);
    }

    @Test
    void unreadableDocumentsExitOne() throws IOException {
        Path f = file("bad.json", "{\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": [}");
        assertEquals(App.FAILED, run("netlist", "validate", f.toString()));
        assertTrue(out.startsWith("error NL001 "), out);
        assertTrue(out.contains("line 1, column 57"), out);
        assertEquals(App.FAILED, run("netlist", "validate", dir.resolve("missing.json").toString()));
        assertTrue(err.contains("cannot read"), err);
    }

    @Test
    void topAndLibraryOptions() throws IOException {
        String user = """
                {"name": "two_bits", "ports": [{"name": "a", "dir": "in", "width": 2}, {"name": "b", "dir": "in", "width": 2},
                   {"name": "s", "dir": "out", "width": 2}, {"name": "c", "dir": "out"}],
                 "nets": [{"name": "c0"}],
                 "instances": [
                   {"name": "f0", "type": "full_adder", "pins": {"a": "a[0]", "b": "b[0]", "cin": "0", "sum": "s[0]", "cout": "c0"}},
                   {"name": "f1", "type": "full_adder", "pins": {"a": "a[1]", "b": "b[1]", "cin": "c0", "sum": "s[1]", "cout": "c"}}]}""";
        Path f = file("user.json", doc("two_bits", user));
        assertEquals(App.FAILED, run("netlist", "validate", f.toString()));
        assertTrue(out.contains("error NL013 two_bits/f0: unknown part type \"full_adder\""), out);
        assertEquals(App.OK, run("netlist", "validate", f.toString(), "--lib", LIB.resolve("arith.json").toString()),
                out);
        assertEquals(App.FAILED, run("netlist", "validate", f.toString(), "--top", "nope"));
        assertTrue(out.contains("error NL014 (document): there is no module \"nope\""), out);

        Path vcd = dir.resolve("two.vcd");
        assertEquals(App.OK, run("netlist", "vcd", f.toString(), "--lib", LIB.resolve("arith.json").toString(),
                "--cycles", "3", "--out", vcd.toString(), "--inputs", "a=1:2:3,b=0b01"), out + err);
        assertTrue(out.startsWith("wrote " + vcd + ": 3 cycles (no clock: inputs applied and settled once per cycle)"),
                out);
        String text = Files.readString(vcd);
        assertTrue(text.contains("$scope module two_bits $end"), text);
        assertTrue(text.contains("$scope module f1 $end"), text);
        assertTrue(text.contains("$scope module ha2 $end"), text);
    }

    @Test
    void vcdOfTheCounter() throws IOException {
        Path vcd = dir.resolve("counter.vcd");
        assertEquals(App.OK, run("netlist", "vcd", LIB.resolve("storage.json").toString(), "--cycles", "20",
                "--out", vcd.toString(), "--timing", "settle"), err);
        assertTrue(out.startsWith("wrote " + vcd + ": 20 cycles of clock clk"), out);
        String text = Files.readString(vcd);
        assertTrue(text.contains("$scope module counter4 $end"), text);
        assertTrue(text.contains("$var wire 4 "), text);
        assertTrue(text.contains(" q [3:0] $end"), text);
        assertTrue(text.contains("b1111 "), text); // counted to 15
    }

    @Test
    void vcdOfTheRegisterWithInputs() throws IOException {
        Path vcd = dir.resolve("reg.vcd");
        assertEquals(App.OK, run("netlist", "vcd", LIB.resolve("storage.json").toString(), "--top", "register8",
                "--cycles", "4", "--out", vcd.toString(), "--inputs", "we=1:0, d=0x5A:0b0000zzzz", "--clock", "clk",
                "--timing", "delta"), err);
        String text = Files.readString(vcd);
        assertTrue(text.contains("b01011010 $"), text); // q after the first edge
        assertTrue(text.contains("b0000zzzz #"), text); // d in the third cycle
        assertTrue(text.contains("$scope module register8 $end"), text);
    }

    @Test
    void vcdErrors() throws IOException {
        String vcd = dir.resolve("x.vcd").toString();
        String storage = LIB.resolve("storage.json").toString();
        Path broken = file("broken.json", doc("m", BROKEN));
        assertEquals(App.FAILED, run("netlist", "vcd", broken.toString(), "--cycles", "1", "--out", vcd));
        assertTrue(out.contains("error NL013"), out);
        Path noTop = file("notop.json", doc(null, WARNS));
        assertEquals(App.USAGE, run("netlist", "vcd", noTop.toString(), "--cycles", "1", "--out", vcd));
        assertTrue(err.contains("choose one with --top"), err);
        Path twoClocks = file("two.json", doc("two", """
                {"name": "two", "ports": [{"name": "c1", "dir": "in"}, {"name": "c2", "dir": "in"},
                   {"name": "d", "dir": "in"}, {"name": "q", "dir": "out", "width": 2}],
                 "instances": [{"name": "f1", "type": "DFF", "pins": {"d": "d", "clk": "c1", "q": "q[0]"}},
                               {"name": "f2", "type": "DFF", "pins": {"d": "d", "clk": "c2", "q": "q[1]"}}]}"""));
        assertEquals(App.USAGE, run("netlist", "vcd", twoClocks.toString(), "--cycles", "1", "--out", vcd));
        assertTrue(err.contains("several clocks [c1, c2]; choose one with --clock"), err);
        assertEquals(App.OK, run("netlist", "vcd", twoClocks.toString(), "--cycles", "2", "--out", vcd,
                "--clock", "c2", "--inputs", "d=1"));
        assertEquals(App.USAGE, run("netlist", "vcd", twoClocks.toString(), "--cycles", "2", "--out", vcd,
                "--clock", "c3"));
        assertTrue(err.contains("c3 is not a clock of two (clocks: c1, c2;"), err);
        assertEquals(App.USAGE, run("netlist", "vcd", storage, "--top", "register8", "--cycles", "1", "--out", vcd,
                "--inputs", "clk=1"));
        assertTrue(err.contains("has no input clk (inputs: we, d; clocks are ticked, not set: clk)"), err);
        assertEquals(App.USAGE, run("netlist", "vcd", storage, "--top", "register8", "--cycles", "1", "--out", vcd,
                "--inputs", "d=0x100"));
        assertTrue(err.contains("does not fit the 8 bit(s) of d"), err);
        assertEquals(App.USAGE, run("netlist", "vcd", storage, "--top", "register8", "--cycles", "1", "--out", vcd,
                "--inputs", "d=twelve"));
        assertTrue(err.contains("not a value for d: twelve"), err);
        assertEquals(App.USAGE, run("netlist", "vcd", storage, "--top", "register8", "--cycles", "1", "--out", vcd,
                "--inputs", "d"));
        assertEquals(App.OK, run("netlist", "vcd", storage, "--top", "register8", "--cycles", "1", "--out", vcd,
                "--inputs", "we=z,d=x"));
        assertTrue(out.startsWith("wrote"), out);
    }

    @Test
    void badCommandLinesExitTwo() {
        String arith = LIB.resolve("arith.json").toString();
        assertEquals(App.USAGE, run("netlist"));
        assertTrue(err.contains("netlist needs a subcommand"), err);
        assertTrue(err.contains("usage: netlist validate FILE"), err);
        assertEquals(App.USAGE, run("netlist", "simulate", arith));
        assertTrue(err.contains("unknown netlist subcommand simulate"), err);
        assertEquals(App.USAGE, run("netlist", "validate"));
        assertTrue(err.contains("netlist validate needs a FILE"), err);
        assertEquals(App.USAGE, run("netlist", "validate", "--top", "x"));
        assertEquals(App.USAGE, run("netlist", "validate", arith, "--top"));
        assertTrue(err.contains("option --top needs a value"), err);
        assertEquals(App.USAGE, run("netlist", "validate", arith, "--cycles", "3"));
        assertTrue(err.contains("unknown option --cycles for netlist validate"), err);
        assertEquals(App.USAGE, run("netlist", "vcd", arith, "--cycles", "3"));
        assertTrue(err.contains("netlist vcd needs --cycles and --out"), err);
        assertEquals(App.USAGE, run("netlist", "vcd", arith, "--cycles", "-3", "--out", "x"));
        assertEquals(App.USAGE, run("netlist", "vcd", arith, "--cycles", "3", "--out", "x", "--timing", "often"));
        assertTrue(err.contains("unknown timing often"), err);
        assertEquals(App.USAGE, run("netlist", "vcd", arith, "--frobnicate", "1"));
        assertEquals(App.USAGE, run("frobnicate"));
        assertTrue(err.contains("expected run-com, debug, vcd-demo, netlist or check"), err);
    }

    @Test
    void vcdEdgeCases() throws IOException {
        String vcd = dir.resolve("e.vcd").toString();
        // a document that cannot be read
        Path bad = file("bad.json", "{\"format\": \"darchan-netlist\", \"version\": 2, \"modules\": []}");
        assertEquals(App.FAILED, run("netlist", "vcd", bad.toString(), "--cycles", "1", "--out", vcd));
        assertTrue(out.startsWith("error NL003"), out);
        // a design with warnings is simulated, and the warnings are shown
        Path warns = file("warns.json", doc("w", WARNS));
        assertEquals(App.OK, run("netlist", "vcd", warns.toString(), "--cycles", "1", "--out", vcd, "--inputs", ""));
        assertTrue(out.contains("1 cycle (no clock"), out);
        assertTrue(out.contains("warning NL032 w/y[1]"), out);
        assertEquals(App.USAGE, run("netlist", "vcd", warns.toString(), "--cycles", "1", "--out", vcd, "--clock",
                "clk"));
        assertTrue(err.contains("clk is not a clock of w (clocks: none;"), err);
        assertEquals(App.USAGE, run("netlist", "vcd", warns.toString(), "--cycles", "1", "--out", vcd, "--inputs",
                "b=1"));
        assertTrue(err.contains("w has no input b (inputs: a)\n"), err);
        for (String bad1 : new String[]{"=1", "a=", "a=0x", "a=0b", "a=0b2"}) {
            assertEquals(App.USAGE, run("netlist", "vcd", warns.toString(), "--cycles", "1", "--out", vcd,
                    "--inputs", bad1), bad1);
        }
        assertEquals(App.USAGE, run("netlist", "vcd", warns.toString(), "--out", vcd));
        // an inout port can be driven
        Path io = file("io.json", doc("io", """
                {"name": "io", "ports": [{"name": "a", "dir": "in"}, {"name": "p", "dir": "inout"}],
                 "instances": [{"name": "t", "type": "TRISTATE", "pins": {"in": "a", "en": "a", "out": "p"}}]}"""));
        assertEquals(App.OK, run("netlist", "vcd", io.toString(), "--cycles", "2", "--out", vcd, "--inputs",
                "a=0,p=1:z"), err);
        assertTrue(Files.readString(Path.of(vcd)).contains("$var wire 1 \" p $end"), Files.readString(Path.of(vcd)));
    }
}
