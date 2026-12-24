package com.darchan.netlist.elaborate;

import com.darchan.netlist.Connection;
import com.darchan.netlist.Direction;
import com.darchan.netlist.Instance;
import com.darchan.netlist.Module;
import com.darchan.netlist.Net;
import com.darchan.netlist.Netlist;
import com.darchan.netlist.Port;
import com.darchan.netlist.Primitive;
import com.darchan.netlist.Signal;
import com.darchan.netlist.validate.NetlistValidator;
import com.darchan.netlist.validate.ValidationReport;
import com.darchan.physical.comp.FlipFlop;
import com.darchan.physical.comp.Register;
import com.darchan.physical.comp.TriStateBuffer;
import com.darchan.physical.logic.AndGate;
import com.darchan.physical.logic.InverterLogicUnit;
import com.darchan.physical.logic.NandGate;
import com.darchan.physical.logic.NorGate;
import com.darchan.physical.logic.OrGate;
import com.darchan.physical.logic.XorGate;
import com.darchan.physical.signal.Bus;
import com.darchan.physical.signal.Clock;
import com.darchan.physical.signal.ConstantSignal;
import com.darchan.physical.signal.ILogicUnit;
import com.darchan.physical.signal.ISignal;
import com.darchan.physical.signal.LogicSignal;
import com.darchan.physical.signal.LogicValue;
import com.darchan.physical.signal.SimpleSignal;
import com.darchan.physical.signal.Wire;
import com.darchan.physical.sim.Simulator;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Builds a running gate-level circuit on a {@link Simulator} from the top module of a netlist.
 *
 * <p><b>Flattening.</b> The module hierarchy is expanded into primitives. Connections through module ports are pure
 * wiring: a submodule's port net and the parent's net it is connected to are the same simulator signal, so crossing a
 * module boundary costs no delta cycle and a clock reaches every flip-flop in the same delta. A net bit with one
 * driver is that driver's output signal; a bit with several drivers (tri-state buses) is a {@link Wire} resolving
 * them; a bit with none is a constant Z.
 *
 * <p><b>Primitives</b> map onto the physical library: gates onto {@link LogicSignal}s with the library's gate units
 * (BUF and XNOR use units of this package with the same pessimistic rules), {@code TRISTATE} onto
 * {@link TriStateBuffer}, a 1-bit {@code DFF} onto {@link FlipFlop} and a wider one onto {@link Register} (one storage
 * element either way, with the write enable built in), {@code CONST} onto constant signals. The four-valued
 * behaviour is therefore exactly that of the Java parts.
 *
 * <p><b>Order and feedback.</b> Primitives are built once their inputs exist. A feedback path (through a flip-flop,
 * or a combinational loop such as a latch) is broken with a {@link Wire} on one net, preferably the D input of a
 * flip-flop, which costs one delta cycle on that net only.
 *
 * <p><b>Names</b> (see {@link NetlistCircuit}): every port and net of every module instance gets a hierarchical name
 * {@code root.inst.inst.net}, and every DFF is a storage element named {@code root.inst.dff}.
 */
public final class Elaborator {

    /** the logic unit of each gate primitive (one per output bit) */
    private static final Map<Primitive, Supplier<ILogicUnit>> GATES = new EnumMap<>(Map.of(
            Primitive.NOT, InverterLogicUnit::new, Primitive.BUF, BufferUnit::new, Primitive.AND, AndGate::new,
            Primitive.OR, OrGate::new, Primitive.NAND, NandGate::new, Primitive.NOR, NorGate::new,
            Primitive.XOR, XorGate::new, Primitive.XNOR, XnorUnit::new));

    /** probe names that would clash with the snapshot fields of a ClockedTarget */
    private static final Set<String> RESERVED_ROOTS = Set.of("state", "tb", "in", "CYCLES", "INSTRUCTIONS");

    private Elaborator() {
    }

    /** elaborates the document's top module, named after itself */
    public static NetlistCircuit elaborate(Netlist netlist) {
        String top = netlist.top().orElseThrow(() -> new IllegalArgumentException("the netlist names no top module;"
                + " choose one (modules: " + String.join(", ", netlist.modules().stream().map(Module::name)
                .toList()) + ")"));
        return elaborate(netlist, top, top);
    }

    /** elaborates module {@code top}, with hierarchical names starting with {@code top} */
    public static NetlistCircuit elaborate(Netlist netlist, String top) {
        return elaborate(netlist, top, top);
    }

    /**
     * Validates the netlist with {@code top} as the top module, then builds it on a new {@link Simulator} and settles
     * it.
     *
     * @param root first segment of every hierarchical name
     * @throws InvalidNetlistException  if validation finds errors (warnings are fine)
     * @throws IllegalArgumentException if {@code root} is not a usable name
     */
    public static NetlistCircuit elaborate(Netlist netlist, String top, String root) {
        Objects.requireNonNull(top, "top");
        if (root == null || !root.matches("[A-Za-z_][A-Za-z0-9_]*") || RESERVED_ROOTS.contains(root)
                || root.equals("X") || root.equals("Z")) {
            throw new IllegalArgumentException("\"" + root + "\" cannot be the root of the hierarchical names (it"
                    + " must be an identifier other than " + String.join(", ", RESERVED_ROOTS.stream().sorted()
                    .toList()) + ", X and Z); choose another root name");
        }
        ValidationReport report = NetlistValidator.validate(netlist, top);
        if (report.hasErrors()) {
            throw new InvalidNetlistException(report);
        }
        Map<String, Module> modules = new HashMap<>();
        for (Module m : netlist.modules()) {
            modules.putIfAbsent(m.name(), m);
        }
        return new Builder(modules, modules.get(top), root).build();
    }

    // ---- flattening -----------------------------------------------------------------------------------------

    /** node ids of the shared constant nodes */
    private static final int ZERO = 0;
    private static final int ONE = 1;

    private static final class Node {
        final List<int[]> drivers = new ArrayList<>(); // {primitive index, output bit}
        final List<Integer> readers = new ArrayList<>();
        ISignal signal;
        Wire wire; // set when the node is a Wire (several drivers, or a placeholder)
        boolean clockSink;
    }

    /** one primitive of the flattened circuit */
    private record Prim(String path, Primitive type, Primitive.Shape shape, Map<String, int[]> pins) {
    }

    private static final class Builder {
        private final Map<String, Module> modules;
        private final Module top;
        private final String root;
        private final Simulator sim = new Simulator();
        private final List<Node> nodes = new ArrayList<>();
        private final List<Prim> prims = new ArrayList<>();
        private final Map<String, int[]> names = new LinkedHashMap<>();

        Builder(Map<String, Module> modules, Module top, String root) {
            this.modules = modules;
            this.top = top;
            this.root = root;
            nodes.add(new Node());
            nodes.add(new Node());
            nodes.get(ZERO).signal = ConstantSignal.OFF;
            nodes.get(ONE).signal = ConstantSignal.ON;
        }

        private int newNode() {
            nodes.add(new Node());
            return nodes.size() - 1;
        }

        private int[] newNodes(int width) {
            int[] ids = new int[width];
            for (int i = 0; i < width; i++) {
                ids[i] = newNode();
            }
            return ids;
        }

        NetlistCircuit build() {
            Map<String, int[]> topPorts = new LinkedHashMap<>();
            for (Port p : top.ports()) {
                topPorts.putIfAbsent(p.name(), newNodes(p.width()));
            }
            instantiate(top, "", topPorts);

            // top-level ports: test-bench inputs, clocks, shared buses
            Map<String, Clock> clocks = new LinkedHashMap<>();
            Map<String, List<SimpleSignal>> drivers = new LinkedHashMap<>();
            for (Port p : top.ports()) {
                if (p.direction() == Direction.OUT) {
                    continue;
                }
                int[] ids = topPorts.get(p.name());
                if (p.direction() == Direction.IN && p.width() == 1 && nodes.get(ids[0]).clockSink) {
                    Clock clk = new Clock(sim, false);
                    nodes.get(ids[0]).signal = clk;
                    clocks.put(p.name(), clk);
                    continue;
                }
                List<SimpleSignal> external = new ArrayList<>();
                for (int id : ids) {
                    SimpleSignal s = new SimpleSignal(sim, LogicValue.Z);
                    external.add(s);
                    Node n = nodes.get(id);
                    if (p.direction() == Direction.IN) {
                        n.signal = s;
                    } else {
                        n.wire = new Wire(sim);
                        n.signal = n.wire;
                        n.wire.connect(s);
                    }
                }
                drivers.put(p.name(), external);
            }
            buildPrimitives();
            sim.settle();
            Map<String, Bus> buses = new LinkedHashMap<>();
            for (Map.Entry<String, int[]> e : names.entrySet()) {
                ISignal[] signals = new ISignal[e.getValue().length];
                for (int i = 0; i < signals.length; i++) {
                    signals[i] = nodes.get(e.getValue()[i]).signal;
                }
                buses.put(e.getKey(), new Bus(signals));
            }
            return new NetlistCircuit(sim, top, root, buses, clocks, drivers);
        }

        /**
         * @param prefix the instance's path below the root, with a trailing dot ({@code ""} for the top,
         *               {@code "u1.u2."} below)
         * @param ports  node ids for the module's ports, as connected by the parent (a port the parent left
         *               unconnected gets fresh nodes)
         */
        private void instantiate(Module m, String prefix, Map<String, int[]> ports) {
            Map<String, int[]> local = new HashMap<>();
            // names are unique within a module (validated), so every port and net is new here
            for (Port p : m.ports()) {
                int[] ids = ports.containsKey(p.name()) ? ports.get(p.name()) : newNodes(p.width());
                local.put(p.name(), ids);
                names.put(prefix + p.name(), ids);
            }
            for (Net n : m.nets()) {
                int[] ids = newNodes(n.width());
                local.put(n.name(), ids);
                names.put(prefix + n.name(), ids);
            }
            for (Instance i : m.instances()) {
                Map<String, int[]> pins = new LinkedHashMap<>();
                for (Connection c : i.connections()) {
                    List<Signal.Bit> bits = c.signal().bits(name -> local.get(name).length);
                    int[] ids = new int[bits.size()];
                    for (int k = 0; k < ids.length; k++) {
                        ids[k] = switch (bits.get(k)) {
                            case Signal.ConstBit cb -> cb.one() ? ONE : ZERO;
                            case Signal.NetBit nb -> local.get(nb.net())[nb.index()];
                        };
                    }
                    pins.put(c.pin(), ids);
                }
                if (i.primitive().isPresent()) {
                    primitive(root + "." + prefix + i.name(), i.primitive().get(), i, pins);
                } else {
                    instantiate(modules.get(i.type()), prefix + i.name() + ".", pins);
                }
            }
        }

        private void primitive(String path, Primitive type, Instance i, Map<String, int[]> pins) {
            Primitive.Shape shape = type.shape(i.params());
            int index = prims.size();
            prims.add(new Prim(path, type, shape, pins));
            for (Primitive.PinSpec p : shape.pins()) {
                int[] ids = pins.get(p.name());
                if (ids == null) {
                    continue;
                }
                for (int k = 0; k < ids.length; k++) {
                    Node n = nodes.get(ids[k]);
                    if (p.direction() == Direction.OUT) {
                        n.drivers.add(new int[]{index, k});
                    } else if (!n.readers.contains(index)) {
                        n.readers.add(index);
                    }
                }
            }
            if (type == Primitive.DFF && pins.containsKey("clk")) {
                nodes.get(pins.get("clk")[0]).clockSink = true;
            }
        }

        // ---- building ---------------------------------------------------------------------------------------

        private final Deque<Integer> ready = new ArrayDeque<>();
        private int[] pending;
        private boolean[] built;

        private void buildPrimitives() {
            for (Node n : nodes) {
                if (n.signal == null && n.drivers.size() != 1) {
                    if (n.drivers.isEmpty()) {
                        n.signal = ConstantSignal.HIGH_Z;
                    } else {
                        n.wire = new Wire(sim);
                        n.signal = n.wire;
                    }
                }
            }
            pending = new int[prims.size()];
            built = new boolean[prims.size()];
            for (int p = 0; p < prims.size(); p++) {
                Set<Integer> missing = new HashSet<>();
                for (Map.Entry<String, int[]> e : prims.get(p).pins().entrySet()) {
                    if (isOutput(prims.get(p), e.getKey())) {
                        continue;
                    }
                    for (int id : e.getValue()) {
                        if (nodes.get(id).signal == null) {
                            missing.add(id);
                        }
                    }
                }
                pending[p] = missing.size();
                if (missing.isEmpty()) {
                    ready.add(p);
                }
            }
            for (int done = 0; done < prims.size(); done++) {
                if (ready.isEmpty()) {
                    breakFeedback();
                }
                int p = ready.poll();
                built[p] = true;
                construct(p);
            }
        }

        private static boolean isOutput(Prim p, String pin) {
            return p.shape().pin(pin).map(s -> s.direction() == Direction.OUT).orElse(false);
        }

        /** nothing is ready: give one primitive (a flip-flop if possible) placeholder wires on its missing inputs */
        private void breakFeedback() {
            int chosen = -1;
            for (int p = 0; p < prims.size(); p++) {
                if (!built[p] && (chosen < 0 || (prims.get(p).type() == Primitive.DFF
                        && prims.get(chosen).type() != Primitive.DFF))) {
                    chosen = p;
                }
            }
            Prim prim = prims.get(chosen);
            for (Map.Entry<String, int[]> e : prim.pins().entrySet()) {
                if (isOutput(prim, e.getKey())) {
                    continue;
                }
                for (int id : e.getValue()) {
                    Node n = nodes.get(id);
                    if (n.signal == null) {
                        n.wire = new Wire(sim);
                        assign(id, n.wire);
                    }
                }
            }
        }

        /** the node's signal is now known: wake the primitives waiting for it */
        private void assign(int id, ISignal signal) {
            Node n = nodes.get(id);
            n.signal = signal;
            for (int reader : n.readers) {
                if (--pending[reader] == 0) { // readers are built only once all their inputs are known
                    ready.add(reader);
                }
            }
        }

        private ISignal in(Prim p, String pin, int bit) {
            int[] ids = p.pins().get(pin);
            return ids == null ? ConstantSignal.HIGH_Z : nodes.get(ids[bit]).signal;
        }

        private void construct(int index) {
            Prim p = prims.get(index);
            int w = p.shape().width();
            ISignal[] out = new ISignal[w];
            switch (p.type()) {
                case NOT, BUF, AND, OR, NAND, NOR, XOR, XNOR -> {
                    for (int k = 0; k < w; k++) {
                        ISignal[] ins = new ISignal[p.type().isMultiInputGate() ? p.shape().inputs() : 1];
                        for (int j = 0; j < ins.length; j++) {
                            ins[j] = in(p, p.type().isMultiInputGate() ? "in" + j : "in", k);
                        }
                        out[k] = new LogicSignal(sim, new Bus(ins), GATES.get(p.type()).get());
                    }
                }
                case TRISTATE -> {
                    ISignal[] data = new ISignal[w];
                    for (int k = 0; k < w; k++) {
                        data[k] = in(p, "in", k);
                    }
                    TriStateBuffer t = new TriStateBuffer(sim, new Bus(data), in(p, "en", 0));
                    for (int k = 0; k < w; k++) {
                        out[k] = t.getOutputBus().getSignal(k);
                    }
                }
                case DFF -> {
                    ISignal[] d = new ISignal[w];
                    for (int k = 0; k < w; k++) {
                        d[k] = in(p, "d", k);
                    }
                    ISignal enable = p.pins().containsKey("en") ? in(p, "en", 0) : null;
                    String init = p.shape().init();
                    if (w == 1) {
                        FlipFlop ff = new FlipFlop(sim, in(p, "clk", 0), new Bus(d), enable, init.equals("1"),
                                p.path());
                        out[0] = ff.getOutputBus().getSignal(0);
                    } else {
                        Register r = new Register(sim, in(p, "clk", 0), new Bus(d), enable, false, p.path());
                        for (int k = 0; k < w; k++) {
                            out[k] = r.getOutputBus().getSignal(k);
                            if (Primitive.Shape.digit(init, k)) {
                                r.force(k, LogicValue.ONE);
                            }
                        }
                    }
                }
                case CONST -> {
                    for (int k = 0; k < w; k++) {
                        out[k] = Primitive.Shape.digit(p.shape().value(), k) ? ConstantSignal.ON : ConstantSignal.OFF;
                    }
                }
            }
            int[] targets = p.pins().get(p.type() == Primitive.DFF ? "q" : "out");
            if (targets == null) {
                return;
            }
            for (int k = 0; k < w; k++) {
                Node n = nodes.get(targets[k]);
                if (n.wire != null) {
                    n.wire.connect(out[k]);
                } else {
                    assign(targets[k], out[k]);
                }
            }
        }
    }
}
