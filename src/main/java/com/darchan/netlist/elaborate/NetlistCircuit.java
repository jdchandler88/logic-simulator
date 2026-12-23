package com.darchan.netlist.elaborate;

import com.darchan.netlist.Direction;
import com.darchan.netlist.Module;
import com.darchan.netlist.Names;
import com.darchan.netlist.Port;
import com.darchan.physical.probe.ClockedTarget;
import com.darchan.physical.probe.ProbeSet;
import com.darchan.physical.probe.ProbeValue;
import com.darchan.physical.signal.Bus;
import com.darchan.physical.signal.Clock;
import com.darchan.physical.signal.IBus;
import com.darchan.physical.signal.IClock;
import com.darchan.physical.signal.LogicValue;
import com.darchan.physical.signal.SimpleSignal;
import com.darchan.physical.sim.Simulator;
import com.darchan.physical.sim.StateElement;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A netlist built and running on a {@link Simulator} (see {@link Elaborator}): drive the top module's inputs, tick its
 * clocks, settle, and read any net as a four-valued {@link ProbeValue}.
 *
 * <p><b>Names.</b> A <em>path</em> names a port or net relative to the top module: {@code sum} is the top's port,
 * {@code u_add.fa3.sum} the net {@code sum} inside instance {@code fa3} inside instance {@code u_add}. Its
 * <em>probe name</em> adds the root in front ({@code adder8.u_add.fa3.sum}); probe names are what {@link #probes()}
 * contains, what a {@link ClockedTarget} snapshot and a {@code VcdWriter} show (each segment before the last becomes a
 * VCD scope). Every DFF is a storage element ({@link StateElement}) named after its instance,
 * {@code root.path.to.dff}, so it appears in target snapshots as {@code state.root.path.to.dff} and is restored by
 * name. Ports connected to each other through the hierarchy are the same signal under several names.
 *
 * <p><b>Inputs</b> of the top module are undriven (Z) until {@link #set} drives them. A clock (a 1-bit input wired
 * straight to flip-flop clock pins, see {@code docs/NETLIST_FORMAT.md}) starts low and is driven only by
 * {@link #tick}. An {@code inout} port can be driven like an input (the test bench is then one more tri-state driver of
 * it) and read like an output.
 */
public final class NetlistCircuit {

    private final Simulator sim;
    private final Module top;
    private final String root;
    private final Map<String, Bus> buses;
    private final Map<String, Clock> clocks;
    private final Map<String, List<SimpleSignal>> drivers;
    private ProbeSet allProbes;

    NetlistCircuit(Simulator sim, Module top, String root, Map<String, Bus> buses, Map<String, Clock> clocks,
                   Map<String, List<SimpleSignal>> drivers) {
        this.sim = sim;
        this.top = top;
        this.root = root;
        this.buses = buses;
        this.clocks = clocks;
        this.drivers = drivers;
    }

    public Simulator simulator() {
        return sim;
    }

    /** the top module */
    public Module top() {
        return top;
    }

    /** the first segment of every probe and storage-element name */
    public String root() {
        return root;
    }

    /** input ports driven with {@link #set}, in port order (not the clocks) */
    public List<String> inputs() {
        return portNames(Direction.IN);
    }

    /** clock inputs, driven with {@link #tick} */
    public List<String> clocks() {
        return List.copyOf(clocks.keySet());
    }

    public List<String> outputs() {
        return portNames(Direction.OUT);
    }

    public List<String> inouts() {
        return portNames(Direction.INOUT);
    }

    private List<String> portNames(Direction dir) {
        List<String> out = new ArrayList<>();
        for (Port p : top.ports()) {
            if (p.direction() == dir && !clocks.containsKey(p.name())) {
                out.add(p.name());
            }
        }
        return out;
    }

    /** every port and net path, top module first, then instance by instance in document order */
    public List<String> paths() {
        return List.copyOf(buses.keySet());
    }

    /** {@code root.path} */
    public String probeName(String path) {
        bus(path);
        return root + "." + path;
    }

    /** the signals of a port or net, bit 0 first */
    public IBus bus(String path) {
        Bus b = buses.get(path);
        if (b == null) {
            throw unknownPath(path);
        }
        return b;
    }

    private IllegalArgumentException unknownPath(String path) {
        String hint = Names.closest(path, buses.keySet()).map(s -> " Did you mean " + s + "?").orElse("");
        return new IllegalArgumentException("no port or net " + path + " in " + top.name() + "." + hint);
    }

    // ---- driving ---------------------------------------------------------------------------------------------

    private List<SimpleSignal> driver(String port) {
        List<SimpleSignal> d = drivers.get(port);
        if (d != null) {
            return d;
        }
        if (clocks.containsKey(port)) {
            throw new IllegalArgumentException(port + " is a clock; drive it with tick(\"" + port + "\")");
        }
        Optional<Port> p = top.port(port);
        if (p.isPresent()) {
            throw new IllegalArgumentException(port + " is an output of " + top.name() + "; only inputs can be set");
        }
        throw new IllegalArgumentException("no input " + port + " in " + top.name() + "; inputs: " + inputs()
                + (inouts().isEmpty() ? "" : ", inouts: " + inouts()));
    }

    /**
     * Drives an input (or inout) port with {@code value}, bit 0 = least significant. Like every write it takes effect
     * when the simulator next runs: call {@link #settle()} (or {@link #tick}).
     *
     * @throws IllegalArgumentException if the port is not an input, or the value does not fit its width
     */
    public void set(String port, long value) {
        List<SimpleSignal> d = driver(port);
        if (d.size() < 64 && (value >>> d.size()) != 0) {
            throw new IllegalArgumentException("value " + value + " does not fit the " + d.size() + " bit(s) of "
                    + port);
        }
        for (int i = 0; i < d.size(); i++) {
            d.get(i).setValue(LogicValue.of((value >>> i & 1) != 0));
        }
    }

    /** drives every bit of an input port with {@code level} ({@link LogicValue#Z} to stop driving it) */
    public void set(String port, LogicValue level) {
        for (SimpleSignal s : driver(port)) {
            s.setValue(level);
        }
    }

    /**
     * Drives an input port bit by bit: {@code bits} holds one of {@code 0 1 z x} per bit, most significant first, as
     * many as the port is wide ({@code "01zx"}); a single character sets every bit.
     */
    public void set(String port, String bits) {
        List<SimpleSignal> d = driver(port);
        if (bits.length() == 1) {
            set(port, level(bits.charAt(0)));
            return;
        }
        if (bits.length() != d.size()) {
            throw new IllegalArgumentException(port + " has " + d.size() + " bit(s) but \"" + bits + "\" gives "
                    + bits.length());
        }
        LogicValue[] levels = new LogicValue[bits.length()];
        for (int i = 0; i < levels.length; i++) {
            levels[i] = level(bits.charAt(bits.length() - 1 - i));
        }
        for (int i = 0; i < levels.length; i++) {
            d.get(i).setValue(levels[i]);
        }
    }

    private static LogicValue level(char c) {
        return switch (Character.toLowerCase(c)) {
            case '0' -> LogicValue.ZERO;
            case '1' -> LogicValue.ONE;
            case 'z' -> LogicValue.Z;
            case 'x' -> LogicValue.X;
            default -> throw new IllegalArgumentException("a bit is 0, 1, z or x, not '" + c + "'");
        };
    }

    /** runs the simulator until nothing changes */
    public void settle() {
        sim.settle();
    }

    /** one clock cycle on the only clock: settle, rising edge, falling edge (each edge settles) */
    public void tick() {
        tick(onlyClock().getKey());
    }

    /** one cycle of clock {@code name}: settle, rising edge, falling edge (each edge settles) */
    public void tick(String name) {
        IClock clk = clock(name);
        sim.settle();
        clk.tick();
        clk.tick();
    }

    /** the clock signal of input {@code name}, low between {@link #tick}s */
    public IClock clock(String name) {
        Clock c = clocks.get(name);
        if (c == null) {
            throw new IllegalArgumentException(name + " is not a clock of " + top.name() + "; clocks: " + clocks()
                    + " (a clock is a 1-bit input wired straight to flip-flop clock pins)");
        }
        return c;
    }

    private Map.Entry<String, Clock> onlyClock() {
        if (clocks.size() != 1) {
            throw new IllegalStateException(top.name() + " has " + clocks.size() + " clocks " + clocks()
                    + "; name the one to tick");
        }
        return clocks.entrySet().iterator().next();
    }

    // ---- reading ---------------------------------------------------------------------------------------------

    /** the four-valued value of a port or net */
    public ProbeValue read(String path) {
        long ones = 0;
        long z = 0;
        long x = 0;
        IBus b = bus(path);
        for (int i = 0; i < b.getSignals().size(); i++) {
            switch (b.getSignal(i).getValue()) {
                case ONE -> ones |= 1L << i;
                case Z -> z |= 1L << i;
                case X -> x |= 1L << i;
                case ZERO -> {
                }
            }
        }
        return new ProbeValue(b.getSignals().size(), ones, z, x);
    }

    /** the value of a port or net with Z and X bits read as 0 (check {@link #read} when they matter) */
    public long value(String path) {
        return read(path).value();
    }

    /** every storage element (one per DFF instance), in construction order */
    public List<StateElement> stateElements() {
        return sim.stateElements();
    }

    /** a probe for every port and net, named {@code root.path} (created once, then shared) */
    public ProbeSet probes() {
        if (allProbes == null) {
            allProbes = new ProbeSet(sim);
            for (Map.Entry<String, Bus> e : buses.entrySet()) {
                allProbes.add(root + "." + e.getKey(), e.getValue());
            }
        }
        return allProbes;
    }

    /**
     * A new probe set with the given ports and nets, and everything below the given instances: {@code "sum"},
     * {@code "u_add"} (all of u_add's nets, recursively).
     */
    public ProbeSet probes(String... paths) {
        ProbeSet set = new ProbeSet(sim);
        for (String path : paths) {
            boolean found = false;
            for (Map.Entry<String, Bus> e : buses.entrySet()) {
                if (e.getKey().equals(path) || e.getKey().startsWith(path + ".")) {
                    String name = root + "." + e.getKey();
                    if (!set.contains(name)) {
                        set.add(name, e.getValue());
                    }
                    found = true;
                }
            }
            if (!found) {
                throw unknownPath(path);
            }
        }
        return set;
    }

    // ---- diagnostics ------------------------------------------------------------------------------------------

    /**
     * A {@link ClockedTarget} on this circuit with every port and net as a probe; see {@link #target(String,
     * ProbeSet, String)}.
     */
    public ClockedTarget target(String machine) {
        return target(machine, probes(), null);
    }

    /**
     * A {@link ClockedTarget}: one step is one cycle of {@code clock}. Every input and inout port is registered as
     * {@code in.<port>} so snapshots hold and restore it; give the target a stimulus that sets the inputs for each
     * cycle. A circuit without clocks gets a free-standing clock, so a step is just "apply the stimulus and settle".
     *
     * @param clock the clock to step, or null for the only one
     */
    public ClockedTarget target(String machine, ProbeSet probes, String clock) {
        IClock clk;
        if (clock != null) {
            clk = clock(clock);
        } else if (clocks.isEmpty()) {
            clk = new Clock(sim, false);
        } else {
            clk = onlyClock().getValue();
        }
        ClockedTarget t = new ClockedTarget(machine, clk, probes);
        for (Map.Entry<String, List<SimpleSignal>> e : drivers.entrySet()) {
            t.addInputs(e.getKey(), new Bus(e.getValue().toArray(new SimpleSignal[0])));
        }
        return t;
    }

    @Override
    public String toString() {
        List<String> parts = new ArrayList<>();
        for (Port p : top.ports()) {
            if (!clocks.containsKey(p.name())) {
                parts.add(p.name() + "=" + read(p.name()));
            }
        }
        return top.name() + ": " + String.join(" ", parts);
    }
}
