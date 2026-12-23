package com.darchan.netlist.elaborate;

import com.darchan.diag.Field;
import com.darchan.diag.Snapshot;
import com.darchan.diag.compare.Granularity;
import com.darchan.diag.compare.Lockstep;
import com.darchan.diag.compare.LockstepResult;
import com.darchan.diag.run.Debugger;
import com.darchan.netlist.Netlist;
import com.darchan.netlist.NetlistReader;
import com.darchan.physical.comp.Counter;
import com.darchan.physical.comp.Register;
import com.darchan.physical.comp.arith.FullAdder;
import com.darchan.physical.comp.arith.HalfAdder;
import com.darchan.physical.comp.arith.RippleCarryAdder;
import com.darchan.physical.comp.i8080.Alu;
import com.darchan.physical.probe.ClockedTarget;
import com.darchan.physical.probe.ProbeSet;
import com.darchan.physical.probe.ProbeValue;
import com.darchan.physical.signal.Bus;
import com.darchan.physical.signal.Clock;
import com.darchan.physical.signal.IBus;
import com.darchan.physical.signal.ISignal;
import com.darchan.physical.signal.LogicValue;
import com.darchan.physical.signal.SimpleSignal;
import com.darchan.physical.sim.Simulator;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Every part in {@code src/main/resources/netlist/lib} runs next to the Java component it re-expresses and must agree
 * bit for bit, including Z and X: exhaustively where the input space allows, otherwise on structured and random
 * vectors; sequential parts in lockstep over many clocks, with narrowing by snapshot/restore.
 */
class LibraryEquivalenceTest {

    static final LogicValue[] LEVELS = {LogicValue.ZERO, LogicValue.ONE, LogicValue.Z, LogicValue.X};

    static Netlist library(String file) {
        try (InputStream in = LibraryEquivalenceTest.class.getResourceAsStream("/netlist/lib/" + file)) {
            assertNotNull(in, file);
            return NetlistReader.read(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * A netlist circuit and a Java component side by side: the same named inputs (Java side: simple signals), the
     * same named outputs (Java side: buses).
     */
    static final class Pair {
        final NetlistCircuit netlist;
        final Simulator sim = new Simulator();
        final Map<String, SimpleSignal[]> inputs = new LinkedHashMap<>();
        final Map<String, IBus> outputs = new LinkedHashMap<>();

        Pair(NetlistCircuit netlist) {
            this.netlist = netlist;
        }

        /** creates Java input signals for a port, initially Z like the netlist's */
        IBus input(String port, int width) {
            SimpleSignal[] s = new SimpleSignal[width];
            for (int i = 0; i < width; i++) {
                s[i] = new SimpleSignal(sim, LogicValue.Z);
            }
            inputs.put(port, s);
            return new Bus(s);
        }

        void output(String port, IBus bus) {
            outputs.put(port, bus);
        }

        void set(String port, long value) {
            netlist.set(port, value);
            SimpleSignal[] s = inputs.get(port);
            for (int i = 0; i < s.length; i++) {
                s[i].setValue(LogicValue.of((value >>> i & 1) != 0));
            }
        }

        void set(String port, LogicValue[] bits) {
            StringBuilder text = new StringBuilder();
            SimpleSignal[] s = inputs.get(port);
            for (int i = s.length - 1; i >= 0; i--) {
                text.append(switch (bits[i]) {
                    case ZERO -> '0';
                    case ONE -> '1';
                    case Z -> 'z';
                    case X -> 'x';
                });
                s[i].setValue(bits[i]);
            }
            netlist.set(port, text.toString());
        }

        /** settles both and fails on the first output that differs */
        void check(String vector) {
            netlist.settle();
            sim.settle();
            for (Map.Entry<String, IBus> e : outputs.entrySet()) {
                String expected = bits(e.getValue());
                String actual = netlist.read(e.getKey()).bits();
                if (!expected.equals(actual)) {
                    fail(e.getKey() + " differs for " + vector + ": Java " + expected + ", netlist " + actual);
                }
            }
        }
    }

    static String bits(IBus bus) {
        List<ISignal> s = bus.getSignals();
        long ones = 0;
        long z = 0;
        long x = 0;
        for (int i = 0; i < s.size(); i++) {
            switch (s.get(i).getValue()) {
                case ONE -> ones |= 1L << i;
                case Z -> z |= 1L << i;
                case X -> x |= 1L << i;
                case ZERO -> {
                }
            }
        }
        return new ProbeValue(s.size(), ones, z, x).bits();
    }

    static IBus concat(IBus... parts) {
        List<ISignal> all = new ArrayList<>();
        for (IBus p : parts) {
            all.addAll(p.getSignals());
        }
        return new Bus(all.toArray(new ISignal[0]));
    }

    // ---- combinational ------------------------------------------------------------------------------------------

    static Pair halfAdder() {
        Pair p = new Pair(Elaborator.elaborate(library("arith.json"), "half_adder"));
        HalfAdder ha = new HalfAdder(p.sim, concat(p.input("a", 1), p.input("b", 1)));
        p.output("sum", new Bus(ha.getSum()));
        p.output("carry", new Bus(ha.getCarry()));
        return p;
    }

    static Pair fullAdder() {
        Pair p = new Pair(Elaborator.elaborate(library("arith.json"), "full_adder"));
        FullAdder fa = new FullAdder(p.sim, concat(p.input("a", 1), p.input("b", 1), p.input("cin", 1)));
        p.output("sum", new Bus(fa.getSum()));
        p.output("cout", new Bus(fa.getCarryOut()));
        return p;
    }

    static Pair adder8() {
        Pair p = new Pair(Elaborator.elaborate(library("arith.json"))); // the document's top
        RippleCarryAdder add = new RippleCarryAdder(p.sim, 8, concat(p.input("a", 8), p.input("b", 8),
                p.input("cin", 1)));
        p.output("sum", add.getOutputBus().slice(new com.darchan.physical.signal.SimpleRange(0, 7)));
        p.output("carry", add.getCarries());
        return p;
    }

    static Pair alu() {
        Pair p = new Pair(Elaborator.elaborate(library("alu8080.json")));
        Alu alu = new Alu(p.sim, concat(p.input("a", 8), p.input("b", 8), p.input("cin", 1), p.input("op", 3)));
        p.output("result", alu.getOutputBus().slice(Alu.RESULT));
        p.output("flags", alu.getOutputBus().slice(Alu.FLAGS));
        return p;
    }

    /** every combination of 0, 1, Z and X on the 1-bit inputs */
    static void allFourValued(Pair p) {
        List<String> ports = List.copyOf(p.inputs.keySet());
        int n = ports.size();
        int combinations = 1 << (2 * n);
        for (int v = 0; v < combinations; v++) {
            StringBuilder vector = new StringBuilder();
            for (int i = 0; i < n; i++) {
                LogicValue level = LEVELS[v >> (2 * i) & 3];
                p.set(ports.get(i), new LogicValue[]{level});
                vector.append(ports.get(i)).append('=').append(level).append(' ');
            }
            p.check(vector.toString());
        }
    }

    @Test
    void halfAdderAllFourValuedInputs() {
        Pair p = halfAdder();
        p.check("power-on (all inputs undriven)");
        allFourValued(p);
    }

    @Test
    void fullAdderAllFourValuedInputs() {
        Pair p = fullAdder();
        p.check("power-on (all inputs undriven)");
        allFourValued(p);
    }

    @Test
    void adder8Exhaustive() {
        Pair p = adder8();
        p.check("power-on (all inputs undriven)");
        for (int cin = 0; cin < 2; cin++) {
            p.set("cin", cin);
            for (int a = 0; a < 256; a++) {
                p.set("a", a);
                for (int b = 0; b < 256; b++) {
                    p.set("b", b);
                    p.netlist.settle();
                    assertEquals((a + b + cin) & 0xFF, p.netlist.value("sum"));
                    p.check("a=" + a + " b=" + b + " cin=" + cin);
                }
            }
        }
    }

    @Test
    void adder8RandomFourValued() {
        Pair p = adder8();
        randomFourValued(p, new Random(8), 3000);
    }

    /** random vectors where each input bit is 0 or 1, and now and then Z or X */
    static void randomFourValued(Pair p, Random rnd, int count) {
        for (int k = 0; k < count; k++) {
            StringBuilder vector = new StringBuilder();
            for (Map.Entry<String, SimpleSignal[]> in : p.inputs.entrySet()) {
                LogicValue[] bits = new LogicValue[in.getValue().length];
                for (int i = 0; i < bits.length; i++) {
                    int r = rnd.nextInt(16);
                    bits[i] = r < 7 ? LogicValue.ZERO : r < 14 ? LogicValue.ONE : r == 14 ? LogicValue.Z : LogicValue.X;
                }
                p.set(in.getKey(), bits);
                vector.append(in.getKey()).append('=').append(p.netlist.read(in.getKey()).bits()).append(' ');
            }
            p.check(vector + "(random four-valued vector " + k + ")");
        }
    }

    @Test
    void aluFourValued() {
        Pair p = alu();
        randomFourValued(p, new Random(80), 4000);
        // an undriven operation input: the decoder makes everything unknown except the fixed flag bits
        p.set("a", 0x12);
        p.set("b", 0x34);
        p.set("cin", 0);
        p.set("op", new LogicValue[]{LogicValue.Z, LogicValue.Z, LogicValue.Z});
        p.check("op undriven");
        assertEquals("xx0x0x1x", p.netlist.read("flags").bits());
    }

    /** every one of the 2^20 input combinations (all 8 operations x 256 x 256 x carry), a few seconds */
    @Test
    void aluExhaustive() {
        Pair p = alu();
        p.check("power-on (all inputs undriven)");
        for (int op = 0; op < 8; op++) {
            p.set("op", op);
            for (int cin = 0; cin < 2; cin++) {
                p.set("cin", cin);
                for (int a = 0; a < 256; a++) {
                    p.set("a", a);
                    for (int b = 0; b < 256; b++) {
                        p.set("b", b);
                        p.check(Alu.Op.values()[op] + " a=" + a + " b=" + b + " cin=" + cin);
                    }
                }
            }
        }
    }

    // ---- sequential ---------------------------------------------------------------------------------------------

    /** a deterministic stimulus value for a cycle: mostly 0/1, sometimes Z (undriven) or X */
    static LogicValue level(long cycle, int salt, int bit) {
        long h = (cycle * 0x9E3779B97F4A7C15L) ^ ((long) salt << 32) ^ bit * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 29;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 32;
        int r = (int) (h & 31);
        return r < 14 ? LogicValue.ZERO : r < 28 ? LogicValue.ONE : r < 30 ? LogicValue.Z : LogicValue.X;
    }

    record Side(ClockedTarget target, NetlistCircuit netlist) {
    }

    /** what drives a register's inputs: d bit {@code bit} (0..7) or, for bit -1, the write enable */
    interface Drive {
        LogicValue level(long cycle, int bit);
    }

    /** d and we mostly 0/1, sometimes Z or X; we = 1 in the first cycles so the register starts known */
    static final Drive RANDOM = (cycle, bit) -> bit < 0 ? (cycle < 4 ? LogicValue.ONE : level(cycle, 2, 0))
            : level(cycle, 1, bit);

    static Side netlistRegister(String text) {
        return netlistRegister(text, RANDOM);
    }

    static ClockedTarget javaRegister() {
        return javaRegister(RANDOM);
    }

    /** register8 from the library as a ClockedTarget */
    static Side netlistRegister(String text, Drive drive) {
        NetlistCircuit c = Elaborator.elaborate(NetlistReader.read(text), "register8");
        ClockedTarget t = c.target("register8", c.probes("q"), null);
        t.setStimulus(cycle -> {
            LogicValue[] d = new LogicValue[8];
            for (int i = 0; i < 8; i++) {
                d[i] = drive.level(cycle, i);
            }
            StringBuilder bits = new StringBuilder();
            for (int i = 7; i >= 0; i--) {
                bits.append("01zx".charAt(d[i].ordinal()));
            }
            c.set("d", bits.toString());
            c.set("we", drive.level(cycle, -1));
        });
        return new Side(t, c);
    }

    /** {@link Register} with a write enable, probes and state named like the netlist's */
    static ClockedTarget javaRegister(Drive drive) {
        Simulator sim = new Simulator();
        Clock clk = new Clock(sim, false);
        SimpleSignal[] d = new SimpleSignal[8];
        for (int i = 0; i < 8; i++) {
            d[i] = new SimpleSignal(sim, LogicValue.Z);
        }
        SimpleSignal we = new SimpleSignal(sim, LogicValue.Z);
        Register r = new Register(sim, clk, new Bus(d), we, false, "register8.r");
        sim.settle();
        ProbeSet probes = new ProbeSet(sim);
        probes.add("register8.q", r.getOutputBus());
        ClockedTarget t = new ClockedTarget("register8", clk, probes);
        t.addInputs("we", new Bus(we));
        t.addInputs("d", new Bus(d));
        t.setStimulus(cycle -> {
            for (int i = 0; i < 8; i++) {
                d[i].setValue(drive.level(cycle, i));
            }
            we.setValue(drive.level(cycle, -1));
        });
        return t;
    }

    static String storageText() {
        try (InputStream in = LibraryEquivalenceTest.class.getResourceAsStream("/netlist/lib/storage.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void stimulusCoversEveryLevel() {
        int[] seen = new int[4];
        for (long c = 0; c < 200; c++) {
            seen[level(c, 1, 0).ordinal()]++;
        }
        for (int n : seen) {
            assertTrue(n > 0, java.util.Arrays.toString(seen));
        }
    }

    @Test
    void register8InLockstepWithFullSnapshots() {
        Side n = netlistRegister(storageText());
        LockstepResult r = Lockstep.builder("java", new Debugger(javaRegister(), null), "netlist",
                        new Debugger(n.target(), null))
                .granularity(Granularity.everySteps(16)).build().run(2000);
        assertFalse(r.diverged(), r::report);
        assertEquals(2000, r.steps());
        // probes, storage element and inputs have the same names on both sides, so whole snapshots compare
        // (.Z/.X mask fields appear only while a bit is Z or X)
        assertEquals(List.of("register8.q", "state.register8.r", "in.we", "in.d", "CYCLES", "INSTRUCTIONS"),
                n.target().snapshot().fieldNames().stream().filter(f -> !f.endsWith(".Z") && !f.endsWith(".X"))
                        .toList());
    }

    @Test
    void register8FaultIsNarrowedToItsCycleBySnapshotRestore() {
        // bit 5 forgets its value whenever the enable is low
        String faulty = storageText().replace("\"in1\": \"q\", \"out\": \"keep\"",
                "\"in1\": \"{q[7:6], 0, q[4:0]}\", \"out\": \"keep\"");
        assertNotEquals(storageText(), faulty);
        // load 0xFF in cycle 39, then hold: the faulty bit drops in cycle 40 and the difference stays
        Drive loadThenHold = (cycle, bit) -> bit < 0 ? LogicValue.of(cycle < 40)
                : cycle == 39 ? LogicValue.ONE : level(cycle, 1, bit);
        LockstepResult coarse = Lockstep.builder("java", new Debugger(javaRegister(loadThenHold), null), "netlist",
                        new Debugger(netlistRegister(faulty, loadThenHold).target(), null))
                .granularity(Granularity.everySteps(32)).build().run(200);
        assertTrue(coarse.diverged(), coarse::report);
        assertEquals(64, coarse.divergence().step(), coarse::report); // seen at the second comparison
        assertEquals(41, coarse.divergence().firstStep().orElseThrow(), coarse::report); // the state after cycle 40
        assertTrue(coarse.report().contains("register8.q expected=FF  actual=DF"), coarse::report);
        // the correct netlist does not diverge under the same stimulus
        assertFalse(Lockstep.builder("java", new Debugger(javaRegister(loadThenHold), null), "netlist",
                        new Debugger(netlistRegister(storageText(), loadThenHold).target(), null))
                .granularity(Granularity.everySteps(32)).build().run(200).diverged());
    }

    @Test
    void counter4InLockstepAndRestored() {
        NetlistCircuit c = Elaborator.elaborate(library("storage.json"));
        assertEquals("counter4", c.top().name());
        ClockedTarget netlist = c.target("counter4", c.probes("q", "next"), null);
        Simulator sim = new Simulator();
        Clock clk = new Clock(sim, false);
        Counter counter = new Counter(sim, clk, 4, "counter4.r");
        sim.settle();
        ProbeSet probes = new ProbeSet(sim);
        probes.add("counter4.q", counter.getOutputBus());
        probes.add("counter4.next", counter.getNextState());
        ClockedTarget java = new ClockedTarget("counter4", clk, probes);
        LockstepResult r = Lockstep.builder("java", new Debugger(java, null), "netlist", new Debugger(netlist, null))
                .granularity(Granularity.everySteps(7)).build().run(100);
        assertFalse(r.diverged(), r::report);
        assertEquals(100 % 16, c.value("q"));

        Snapshot at100 = netlist.snapshot();
        assertEquals(java.snapshot().fieldNames(), at100.fieldNames());
        assertEquals(100 % 16, at100.value("state.counter4.r"));
        for (int i = 0; i < 9; i++) {
            netlist.step();
        }
        assertEquals((100 + 9) % 16, c.value("q"));
        netlist.restore(at100);
        assertEquals(100 % 16, c.value("q"));
        assertEquals(at100, netlist.snapshot());
        // a state with an unknown bit restores, and the X propagates through the next-state logic
        Snapshot unknown = Snapshot.builder("counter4").fields(at100.fields())
                .field(Field.hex("state.counter4.r.X", 4, 0b0001)).build();
        assertThrows(IllegalStateException.class, () -> netlist.restore(unknown)); // probes q, next now differ
        assertEquals("010x", c.read("q").bits());
        assertEquals("xxxx".length(), c.read("next").bits().length());
        assertEquals('x', c.read("next").bits().charAt(3));
    }
}
