package com.darchan.netlist.elaborate;

import com.darchan.diag.Snapshot;
import com.darchan.diag.compare.Lockstep;
import com.darchan.diag.compare.LockstepResult;
import com.darchan.diag.run.Debugger;
import com.darchan.netlist.DiagnosticCode;
import com.darchan.netlist.Netlist;
import com.darchan.netlist.NetlistReader;
import com.darchan.physical.probe.ClockedTarget;
import com.darchan.physical.probe.ProbeSet;
import com.darchan.physical.signal.LogicValue;
import com.darchan.physical.sim.StateElement;
import com.darchan.physical.wave.VcdWriter;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ElaboratorTest {

    static final String HALF_ADDER = """
            {"name": "half_adder",
             "ports": [{"name": "a", "dir": "in"}, {"name": "b", "dir": "in"},
                       {"name": "sum", "dir": "out"}, {"name": "carry", "dir": "out"}],
             "instances": [{"name": "x1", "type": "XOR", "pins": {"in0": "a", "in1": "b", "out": "sum"}},
                           {"name": "a1", "type": "AND", "pins": {"in0": "a", "in1": "b", "out": "carry"}}]}""";

    static final String FULL_ADDER = """
            {"name": "full_adder",
             "ports": [{"name": "a", "dir": "in"}, {"name": "b", "dir": "in"}, {"name": "cin", "dir": "in"},
                       {"name": "sum", "dir": "out"}, {"name": "cout", "dir": "out"}],
             "nets": [{"name": "s1"}, {"name": "c1"}, {"name": "c2"}],
             "instances": [
               {"name": "ha1", "type": "half_adder", "pins": {"a": "a", "b": "b", "sum": "s1", "carry": "c1"}},
               {"name": "ha2", "type": "half_adder", "pins": {"a": "s1", "b": "cin", "sum": "sum", "carry": "c2"}},
               {"name": "or1", "type": "OR", "pins": {"in0": "c1", "in1": "c2", "out": "cout"}}]}""";

    /** a 4-bit register with write enable and init 0b1010, plus a toggle bit */
    static final String REG = """
            {"name": "reg4",
             "ports": [{"name": "clk", "dir": "in"}, {"name": "we", "dir": "in"}, {"name": "d", "dir": "in", "width": 4},
                       {"name": "q", "dir": "out", "width": 4}, {"name": "t", "dir": "out"}],
             "nets": [{"name": "nt"}],
             "instances": [
               {"name": "r", "type": "DFF", "params": {"width": 4, "init": "0b1010"},
                "pins": {"d": "d", "clk": "clk", "en": "we", "q": "q"}},
               {"name": "tff", "type": "DFF", "params": {"init": "1"}, "pins": {"d": "nt", "clk": "clk", "q": "t"}},
               {"name": "inv", "type": "NOT", "pins": {"in": "t", "out": "nt"}}]}""";

    static Netlist doc(String... modules) {
        return NetlistReader.read("{\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": ["
                + String.join(",", modules) + "]}");
    }

    @Test
    void fullAdderTruthTableAndHierarchicalNames() {
        NetlistCircuit c = Elaborator.elaborate(doc(HALF_ADDER, FULL_ADDER), "full_adder");
        assertEquals("full_adder", c.root());
        assertEquals(List.of("a", "b", "cin"), c.inputs());
        assertEquals(List.of("sum", "cout"), c.outputs());
        assertEquals(List.of(), c.clocks());
        for (int v = 0; v < 8; v++) {
            c.set("a", v & 1);
            c.set("b", v >> 1 & 1);
            c.set("cin", v >> 2 & 1);
            c.settle();
            int total = (v & 1) + (v >> 1 & 1) + (v >> 2 & 1);
            assertEquals(total & 1, c.value("sum"), "v=" + v);
            assertEquals(total >> 1, c.value("cout"), "v=" + v);
            assertEquals(((v & 1) ^ (v >> 1 & 1)), c.value("ha1.sum"));
            assertEquals(c.value("s1"), c.value("ha2.a"));
        }
        assertEquals(List.of("a", "b", "cin", "sum", "cout", "s1", "c1", "c2", "ha1.a", "ha1.b", "ha1.sum",
                "ha1.carry", "ha2.a", "ha2.b", "ha2.sum", "ha2.carry"), c.paths());
        assertEquals("full_adder.ha2.sum", c.probeName("ha2.sum"));
        ProbeSet probes = c.probes();
        assertSame(probes, c.probes());
        assertEquals(c.read("ha1.carry"), probes.read("full_adder.ha1.carry"));
        assertEquals(List.of("full_adder.ha1.a", "full_adder.ha1.b", "full_adder.ha1.sum", "full_adder.ha1.carry"),
                c.probes("ha1").probes().stream().map(p -> p.name()).toList());
        assertTrue(c.toString().startsWith("full_adder: a=1 b=1 cin=1 sum=1 cout=1"), c::toString);
    }

    @Test
    void portsAreWiringNotLogic() {
        NetlistCircuit c = Elaborator.elaborate(doc(HALF_ADDER, FULL_ADDER), "full_adder");
        assertSame(c.bus("s1").getSignal(0), c.bus("ha1.sum").getSignal(0));
        assertSame(c.bus("s1").getSignal(0), c.bus("ha2.a").getSignal(0));
    }

    @Test
    void undrivenInputsAreZAndGatesTurnThemIntoX() {
        NetlistCircuit c = Elaborator.elaborate(doc(HALF_ADDER, FULL_ADDER), "full_adder");
        assertEquals("z", c.read("a").bits());
        assertEquals("x", c.read("sum").bits());
        c.set("a", 0);
        c.set("b", 0);
        c.settle();
        assertEquals("0", c.read("ha1.carry").bits()); // 0 AND anything is 0
        assertEquals("0", c.read("cout").bits()); // c2 = s1 AND cin = 0 AND Z = 0
        assertEquals("x", c.read("sum").bits()); // but s1 XOR Z is unknown
        c.set("cin", LogicValue.ONE);
        c.settle();
        assertEquals("0", c.read("cout").bits());
        assertEquals("1", c.read("sum").bits());
        c.set("cin", "z");
        c.settle();
        assertEquals("x", c.read("sum").bits());
    }

    @Test
    void registersAreStateElementsNamedByPath() {
        NetlistCircuit c = Elaborator.elaborate(doc(REG), "reg4", "cpu");
        assertEquals(List.of("clk"), c.clocks());
        assertEquals(List.of("we", "d"), c.inputs());
        List<String> names = c.stateElements().stream().map(StateElement::name).toList();
        assertEquals(List.of("cpu.r", "cpu.tff"), names);
        assertEquals(0b1010, c.value("q"));
        assertEquals(1, c.value("t"));
        c.set("we", 0);
        c.set("d", 0b0110);
        c.tick();
        assertEquals(0b1010, c.value("q"));
        assertEquals(0, c.value("t"));
        c.set("we", 1);
        c.tick("clk");
        assertEquals(0b0110, c.value("q"));
        assertEquals(1, c.value("t"));
        c.set("d", "zz01");
        c.tick();
        assertEquals("zz01".replace('z', 'x'), c.read("q").bits()); // a register latches Z as X
    }

    @Test
    void clockedTargetSnapshotsAndRestoresByName() {
        NetlistCircuit c = Elaborator.elaborate(doc(REG), "reg4");
        ClockedTarget t = c.target("reg4");
        t.setStimulus(cycle -> {
            c.set("we", cycle % 3 == 0 ? 1 : 0);
            c.set("d", cycle & 0xF);
        });
        for (int i = 0; i < 4; i++) {
            t.step();
        }
        Snapshot s = t.snapshot();
        assertEquals(0b0011, s.value("state.reg4.r"));
        assertEquals(0b0011, s.value("reg4.q"));
        assertTrue(s.field("in.we").isPresent());
        assertTrue(s.field("in.d").isPresent());
        assertFalse(s.field("in.clk").isPresent());
        for (int i = 0; i < 5; i++) {
            t.step();
        }
        assertNotEquals(s, t.snapshot());
        t.restore(s);
        assertEquals(0b0011, c.value("q"));
        assertEquals(s.value("reg4.t"), c.value("t"));
        assertEquals(s.fieldNames(), t.snapshot().fieldNames());
    }

    @Test
    void lockstepNarrowsAFaultToTheCycle() {
        Lockstep.Builder b = Lockstep.builder("good", new Debugger(target(false), null), "bad",
                new Debugger(target(true), null));
        LockstepResult r = b.granularity(com.darchan.diag.compare.Granularity.everySteps(8)).build().run(40);
        assertTrue(r.diverged(), r::report);
        assertEquals(8, r.divergence().step(), r::report); // seen at the first coarse comparison
        // narrowed by snapshot/restore to the faulty write, in cycle 5 counting from 0
        assertEquals(6, r.divergence().firstStep().orElseThrow(), r::report);
        assertTrue(r.report().contains("reg4.q"), r::report);
    }

    /** reg4 counting up through its d input; the faulty one stops loading in cycle 5 */
    private static ClockedTarget target(boolean fault) {
        NetlistCircuit c = Elaborator.elaborate(doc(REG), "reg4");
        ClockedTarget t = c.target("reg4");
        t.setStimulus(cycle -> {
            c.set("we", fault && cycle >= 5 ? 0 : 1); // the faulty side stops writing in cycle 5
            c.set("d", (cycle + 1) & 0xF);
        });
        return t;
    }

    @Test
    void vcdUsesHierarchicalScopes() {
        NetlistCircuit c = Elaborator.elaborate(doc(HALF_ADDER, FULL_ADDER), "full_adder");
        StringWriter out = new StringWriter();
        try (VcdWriter w = VcdWriter.builder(c.probes()).to(out)) {
            c.set("a", 1);
            c.set("b", 1);
            c.set("cin", 0);
            c.settle();
        }
        String vcd = out.toString();
        assertTrue(vcd.contains("$scope module full_adder $end"), vcd);
        assertTrue(vcd.contains("$scope module ha1 $end"), vcd);
        assertTrue(vcd.contains(" carry $end"), vcd);
    }

    @Test
    void tristateBusAndInoutPorts() {
        Netlist n = doc("""
                {"name": "bus2",
                 "ports": [{"name": "a", "dir": "in", "width": 2}, {"name": "b", "dir": "in", "width": 2},
                           {"name": "sel", "dir": "in"}, {"name": "bus", "dir": "inout", "width": 2}],
                 "nets": [{"name": "nsel"}],
                 "instances": [
                   {"name": "i", "type": "NOT", "pins": {"in": "sel", "out": "nsel"}},
                   {"name": "ta", "type": "TRISTATE", "params": {"width": 2}, "pins": {"in": "a", "en": "nsel", "out": "bus"}},
                   {"name": "tb", "type": "TRISTATE", "params": {"width": 2}, "pins": {"in": "b", "en": "sel", "out": "bus"}}]}""");
        NetlistCircuit c = Elaborator.elaborate(n, "bus2");
        assertEquals(List.of("bus"), c.inouts());
        c.set("a", 0b01);
        c.set("b", 0b10);
        c.set("sel", 0);
        c.settle();
        assertEquals("01", c.read("bus").bits());
        c.set("sel", 1);
        c.settle();
        assertEquals("10", c.read("bus").bits());
        c.set("bus", 0b10); // the test bench agrees with tb
        c.settle();
        assertEquals("10", c.read("bus").bits());
        c.set("bus", 0b01); // and now fights it
        c.settle();
        assertEquals("xx", c.read("bus").bits());
        c.set("sel", LogicValue.Z);
        c.set("bus", LogicValue.Z);
        c.settle();
        assertEquals("xx", c.read("bus").bits());
    }

    @Test
    void srLatchSettlesThroughItsLoop() {
        Netlist n = doc("""
                {"name": "latch",
                 "ports": [{"name": "s", "dir": "in"}, {"name": "r", "dir": "in"}, {"name": "q", "dir": "out"}],
                 "nets": [{"name": "qn"}],
                 "instances": [
                   {"name": "nor1", "type": "NOR", "pins": {"in0": "r", "in1": "qn", "out": "q"}},
                   {"name": "nor2", "type": "NOR", "pins": {"in0": "s", "in1": "q", "out": "qn"}}]}""");
        NetlistCircuit c = Elaborator.elaborate(n, "latch");
        c.set("s", 1);
        c.set("r", 0);
        c.settle();
        assertEquals(1, c.value("q"));
        c.set("s", 0);
        c.settle();
        assertEquals(1, c.value("q")); // remembered
        c.set("r", 1);
        c.settle();
        assertEquals(0, c.value("q"));
        assertEquals(1, c.value("qn"));
    }

    @Test
    void constantsSlicesConcatAndAllGates() {
        Netlist n = doc("""
                {"name": "g",
                 "ports": [{"name": "a", "dir": "in", "width": 4}, {"name": "y", "dir": "out", "width": 8},
                           {"name": "k", "dir": "out", "width": 3}, {"name": "sw", "dir": "out", "width": 4}],
                 "instances": [
                   {"name": "and", "type": "AND", "params": {"inputs": 4}, "pins": {"in0": "a[0]", "in1": "a[1]", "in2": "a[2]", "in3": "a[3]", "out": "y[0]"}},
                   {"name": "or", "type": "OR", "params": {"inputs": 3}, "pins": {"in0": "a[0]", "in1": "a[1]", "in2": "a[2]", "out": "y[1]"}},
                   {"name": "nand", "type": "NAND", "pins": {"in0": "a[0]", "in1": "a[1]", "out": "y[2]"}},
                   {"name": "nor", "type": "NOR", "pins": {"in0": "a[0]", "in1": "a[1]", "out": "y[3]"}},
                   {"name": "xor", "type": "XOR", "params": {"inputs": 4}, "pins": {"in0": "a[0]", "in1": "a[1]", "in2": "a[2]", "in3": "a[3]", "out": "y[4]"}},
                   {"name": "xnor", "type": "XNOR", "params": {"inputs": 4}, "pins": {"in0": "a[0]", "in1": "a[1]", "in2": "a[2]", "in3": "a[3]", "out": "y[5]"}},
                   {"name": "buf", "type": "BUF", "pins": {"in": "a[3]", "out": "y[6]"}},
                   {"name": "not", "type": "NOT", "pins": {"in": "a[3]", "out": "y[7]"}},
                   {"name": "c", "type": "CONST", "params": {"value": "0b101"}, "pins": {"out": "k"}},
                   {"name": "s", "type": "BUF", "params": {"width": 4}, "pins": {"in": "{a[1:0], 1, a[3]}", "out": "sw"}}]}""");
        NetlistCircuit c = Elaborator.elaborate(n, "g");
        assertEquals(0b101, c.value("k"));
        for (int a = 0; a < 16; a++) {
            c.set("a", a);
            c.settle();
            int b0 = a & 1;
            int b1 = a >> 1 & 1;
            int b3 = a >> 3 & 1;
            int ones = Integer.bitCount(a);
            int expected = (a == 15 ? 1 : 0) | ((a & 7) != 0 ? 2 : 0) | ((b0 & b1) == 0 ? 4 : 0)
                    | ((b0 | b1) == 0 ? 8 : 0) | ((ones & 1) << 4) | ((~ones & 1) << 5) | (b3 << 6) | ((1 - b3) << 7);
            assertEquals(expected, c.value("y"), "a=" + a);
            assertEquals((a & 3) << 2 | 2 | b3, c.value("sw"), "a=" + a);
        }
        c.set("a", "1z11");
        c.settle();
        assertEquals(LogicValue.X, c.read("y").bit(5)); // XNOR of a Z is X
        assertEquals(LogicValue.X, c.read("y").bit(4));
        assertEquals(LogicValue.ONE, c.read("y").bit(1)); // 1 OR anything is 1
        c.set("a", "z111");
        c.settle();
        assertEquals(LogicValue.X, c.read("y").bit(6)); // BUF of Z is X
    }

    @Test
    void wideRegisterFeedbackIsBrokenAtTheFlipFlop() {
        Netlist n = doc("""
                {"name": "cnt",
                 "ports": [{"name": "clk", "dir": "in"}, {"name": "q", "dir": "out", "width": 2}],
                 "nets": [{"name": "nq", "width": 2}, {"name": "c"}],
                 "instances": [
                   {"name": "r", "type": "DFF", "params": {"width": 2}, "pins": {"d": "nq", "clk": "clk", "q": "q"}},
                   {"name": "n0", "type": "NOT", "pins": {"in": "q[0]", "out": "nq[0]"}},
                   {"name": "x1", "type": "XOR", "pins": {"in0": "q[1]", "in1": "q[0]", "out": "nq[1]"}},
                   {"name": "unusedClockReader", "type": "BUF", "pins": {"in": "clk", "out": "c"}}]}""");
        NetlistCircuit c = Elaborator.elaborate(n.withTop("cnt"));
        for (int i = 0; i < 9; i++) {
            assertEquals(i & 3, c.value("q"), "cycle " + i);
            c.tick();
        }
        assertEquals(0, c.value("c"));
    }

    @Test
    void unconnectedPinsReadZAndOutputsMayBeLeftOpen() {
        Netlist n = doc(HALF_ADDER, """
                {"name": "t", "ports": [{"name": "a", "dir": "in"}, {"name": "y", "dir": "out"}],
                 "instances": [{"name": "h", "type": "half_adder", "pins": {"a": "a", "sum": "y"}},
                               {"name": "d", "type": "DFF", "pins": {"d": "a"}}]}""");
        NetlistCircuit c = Elaborator.elaborate(n, "t");
        c.set("a", 1);
        c.settle();
        assertEquals("x", c.read("y").bits());
        assertEquals("z", c.read("h.b").bits());
        assertEquals("x", c.read("h.carry").bits()); // 1 AND Z
    }

    @Test
    void multipleClocks() {
        Netlist n = doc("""
                {"name": "two", "ports": [{"name": "c1", "dir": "in"}, {"name": "c2", "dir": "in"},
                   {"name": "d", "dir": "in"}, {"name": "q", "dir": "out", "width": 2}],
                 "instances": [{"name": "f1", "type": "DFF", "pins": {"d": "d", "clk": "c1", "q": "q[0]"}},
                               {"name": "f2", "type": "DFF", "pins": {"d": "d", "clk": "c2", "q": "q[1]"}}]}""");
        NetlistCircuit c = Elaborator.elaborate(n, "two");
        assertEquals(List.of("c1", "c2"), c.clocks());
        c.set("d", 1);
        c.tick("c2");
        assertEquals(0b10, c.value("q"));
        assertThrows(IllegalStateException.class, c::tick);
        assertThrows(IllegalStateException.class, () -> c.target("two"));
        ClockedTarget t = c.target("two", c.probes("q"), "c1");
        t.step();
        assertEquals(0b11, c.value("q"));
        assertEquals(LogicValue.ZERO, c.clock("c1").getValue());
    }

    @Test
    void errorsAreExplained() {
        Netlist bad = doc("{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"nope\"}]}");
        InvalidNetlistException e = assertThrows(InvalidNetlistException.class, () -> Elaborator.elaborate(bad, "m"));
        assertEquals(DiagnosticCode.NL013, e.report().errors().get(0).code());
        assertTrue(e.getMessage().contains("cannot be simulated"), e::getMessage);
        IllegalArgumentException noTop = assertThrows(IllegalArgumentException.class,
                () -> Elaborator.elaborate(doc(HALF_ADDER)));
        assertTrue(noTop.getMessage().contains("modules: half_adder"), noTop::getMessage);
        for (String root : new String[]{"state", "in", "tb", "CYCLES", "INSTRUCTIONS", "X", "Z", "a.b", "", null}) {
            assertThrows(IllegalArgumentException.class, () -> Elaborator.elaborate(doc(HALF_ADDER), "half_adder",
                    root), String.valueOf(root));
        }

        NetlistCircuit c = Elaborator.elaborate(doc(REG), "reg4");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> c.set("clk", 1)).getMessage()
                .contains("tick(\"clk\")"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> c.set("q", 1)).getMessage()
                .contains("only inputs can be set"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> c.set("dd", 1)).getMessage()
                .contains("inputs: [we, d]"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> c.set("d", 16)).getMessage()
                .contains("does not fit the 4 bit(s) of d"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> c.set("d", "01")).getMessage()
                .contains("d has 4 bit(s)"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> c.set("d", "012z")).getMessage()
                .contains("not '2'"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> c.read("qq")).getMessage()
                .contains("Did you mean q?"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> c.clock("we")).getMessage()
                .contains("clocks: [clk]"));
        assertThrows(IllegalArgumentException.class, () -> c.probes("nothing"));
        c.set("d", -1L >>> 60);
        c.set("d", "x");
        c.settle();
        assertEquals("xxxx", c.read("d").bits());
    }

    @Test
    void sixtyFourBitPortsAndCombinationalTarget() {
        Netlist n = doc("""
                {"name": "w", "ports": [{"name": "a", "dir": "in", "width": 64}, {"name": "y", "dir": "out", "width": 64}],
                 "instances": [{"name": "n", "type": "NOT", "params": {"width": 64}, "pins": {"in": "a", "out": "y"}}]}""");
        NetlistCircuit c = Elaborator.elaborate(n, "w", "wide");
        assertEquals("wide.y", c.probeName("y"));
        c.set("a", 0x0123_4567_89AB_CDEFL);
        c.settle();
        assertEquals(~0x0123_4567_89AB_CDEFL, c.value("y"));
        c.set("a", -1L);
        ClockedTarget t = c.target("w");
        t.step();
        assertEquals(0, c.value("y"));
    }

    @Test
    void internalTristateNetAndSharedInputs() {
        Netlist n = doc("""
                {"name": "mux",
                 "ports": [{"name": "a", "dir": "in"}, {"name": "b", "dir": "in"}, {"name": "s", "dir": "in"},
                           {"name": "y", "dir": "out"}, {"name": "both", "dir": "out"}, {"name": "zero", "dir": "out"}],
                 "nets": [{"name": "ns"}, {"name": "line"}],
                 "instances": [
                   {"name": "i", "type": "NOT", "pins": {"in": "s", "out": "ns"}},
                   {"name": "ta", "type": "TRISTATE", "pins": {"in": "a", "en": "ns", "out": "line"}},
                   {"name": "tb", "type": "TRISTATE", "pins": {"in": "b", "en": "s", "out": "line"}},
                   {"name": "o", "type": "BUF", "pins": {"in": "line", "out": "y"}},
                   {"name": "sq", "type": "AND", "pins": {"in0": "a", "in1": "a", "out": "both"}},
                   {"name": "k", "type": "AND", "pins": {"in0": "a", "in1": "0", "out": "zero"}}]}""");
        NetlistCircuit c = Elaborator.elaborate(n, "mux");
        assertSame(c.simulator(), c.probes().simulator());
        assertEquals("mux", c.top().name());
        for (int v = 0; v < 8; v++) {
            c.set("a", v & 1);
            c.set("b", v >> 1 & 1);
            c.set("s", v >> 2);
            c.settle();
            assertEquals(v >> 2 == 0 ? v & 1 : v >> 1 & 1, c.value("y"), "v=" + v);
            assertEquals(v & 1, c.value("both"));
            assertEquals(0, c.value("zero"));
        }
        c.set("s", "z");
        c.settle();
        assertEquals("x", c.read("line").bits()); // both buffers may be on: unknown
        assertEquals(List.of("mux.a", "mux.y"), c.probes("a", "y", "a").probes().stream().map(p -> p.name()).toList());
    }

    @Test
    void latchFeedingAFlipFlop() {
        // the builder is stuck twice: on the DFF (no inputs known) and on the latch loop
        Netlist n = doc("""
                {"name": "lf",
                 "ports": [{"name": "clk", "dir": "in"}, {"name": "s", "dir": "in"}, {"name": "r", "dir": "in"},
                           {"name": "q", "dir": "out"}],
                 "nets": [{"name": "lq"}, {"name": "lqn"}],
                 "instances": [
                   {"name": "nor1", "type": "NOR", "pins": {"in0": "r", "in1": "lqn", "out": "lq"}},
                   {"name": "nor2", "type": "NOR", "pins": {"in0": "s", "in1": "lq", "out": "lqn"}},
                   {"name": "ff", "type": "DFF", "pins": {"d": "lq", "clk": "clk", "q": "q"}}]}""");
        NetlistCircuit c = Elaborator.elaborate(n, "lf");
        c.set("s", 1);
        c.set("r", 0);
        c.tick();
        assertEquals(1, c.value("q"));
        c.set("s", 0);
        c.tick();
        assertEquals(1, c.value("q"));
        c.set("r", 1);
        c.tick();
        assertEquals(0, c.value("q"));
        assertEquals("lf: s=0 r=1 q=0", c.toString());
    }

    @Test
    void messagesNameInoutsAndUnknownProbePaths() {
        Netlist n = doc("""
                {"name": "io", "ports": [{"name": "a", "dir": "in"}, {"name": "p", "dir": "inout"}],
                 "instances": [{"name": "t", "type": "TRISTATE", "pins": {"in": "a", "en": "a", "out": "p"}}]}""");
        NetlistCircuit c = Elaborator.elaborate(n, "io");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> c.set("b", 1));
        assertEquals("no input b in io; inputs: [a], inouts: [p]", e.getMessage());
        e = assertThrows(IllegalArgumentException.class, () -> c.probes("a", "pp"));
        assertTrue(e.getMessage().contains("no port or net pp in io. Did you mean p?"), e::getMessage);
    }

    @Test
    void bufferAndXnorUnits() {
        com.darchan.physical.sim.Simulator sim = new com.darchan.physical.sim.Simulator();
        com.darchan.physical.signal.SimpleSignal x = new com.darchan.physical.signal.SimpleSignal(sim, true);
        com.darchan.physical.signal.SimpleSignal y = new com.darchan.physical.signal.SimpleSignal(sim, false);
        BufferUnit buf = new BufferUnit();
        assertTrue(buf.evaluate(new com.darchan.physical.signal.Bus(x)));
        assertFalse(buf.evaluate(new com.darchan.physical.signal.Bus(y)));
        assertEquals(1, buf.getAllowedInputBusWidth().getMax());
        XnorUnit xnor = new XnorUnit();
        assertFalse(xnor.evaluate(new com.darchan.physical.signal.Bus(x, y)));
        assertTrue(xnor.evaluate(new com.darchan.physical.signal.Bus(x, x)));
        assertEquals(2, xnor.getAllowedInputBusWidth().getMin());
    }
}
