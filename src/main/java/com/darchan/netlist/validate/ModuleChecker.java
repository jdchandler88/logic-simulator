package com.darchan.netlist.validate;

import com.darchan.netlist.Connection;
import com.darchan.netlist.Diagnostic;
import com.darchan.netlist.DiagnosticCode;
import com.darchan.netlist.Direction;
import com.darchan.netlist.Instance;
import com.darchan.netlist.Location;
import com.darchan.netlist.Module;
import com.darchan.netlist.Names;
import com.darchan.netlist.Net;
import com.darchan.netlist.Port;
import com.darchan.netlist.Primitive;
import com.darchan.netlist.Signal;
import com.darchan.netlist.validate.ModuleSummary.PortBit;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/** Checks one module and summarises it for its parents. See {@link NetlistValidator}. */
final class ModuleChecker {

    /** who drives a net bit */
    private enum DriverKind {
        /** an {@code in} port: driven from outside */
        OUTSIDE(true, false),
        /** an {@code inout} port: may be driven from outside */
        OUTSIDE_SHARED(true, true),
        /** an output of a gate, flip-flop, constant or submodule */
        OUTPUT(false, false),
        /** an output that can let go of the net: a tri-state buffer, an inout pin, a tri-state submodule output */
        SHARED(false, true);

        final boolean outside;
        final boolean tristate;

        DriverKind(boolean outside, boolean tristate) {
            this.outside = outside;
            this.tristate = tristate;
        }
    }

    private record Driver(String label, DriverKind kind) {
    }

    private static final class BitInfo {
        final List<Driver> drivers = new ArrayList<>();
        final List<String> readers = new ArrayList<>();
        final List<String> clockSinks = new ArrayList<>();
        boolean suppressed;
    }

    private record Edge(Signal.NetBit to, String via) {
    }

    /** the pins of an instance and how to describe it in messages */
    private record Part(List<Primitive.PinSpec> pins, String what, Primitive primitive, Module module) {
    }

    private final Module module;
    private final Function<String, Optional<Module>> modules;
    private final Function<String, ModuleSummary> summaries;
    private final List<String> typeNames;
    private final List<Diagnostic> out;

    private final Map<String, Integer> widths = new LinkedHashMap<>();
    private final Map<String, Port> ports = new HashMap<>();
    private final Map<String, BitInfo[]> bits = new LinkedHashMap<>();
    private final Map<Signal.NetBit, List<Edge>> edges = new LinkedHashMap<>();

    /**
     * @param modules   type lookup (the first module of each name)
     * @param summaries summaries of the modules this one may instantiate ({@link ModuleSummary#NONE} if unknown)
     * @param typeNames every module and primitive name, for hints
     */
    ModuleChecker(Module module, Function<String, Optional<Module>> modules,
                  Function<String, ModuleSummary> summaries, List<String> typeNames, List<Diagnostic> out) {
        this.module = module;
        this.modules = modules;
        this.summaries = summaries;
        this.typeNames = typeNames;
        this.out = out;
    }

    ModuleSummary check() {
        checkNames();
        for (Port p : module.ports()) {
            if (!widths.containsKey(p.name())) {
                declare(p.name(), p.width());
                ports.put(p.name(), p);
                for (BitInfo b : bits.get(p.name())) {
                    switch (p.direction()) {
                        case IN -> b.drivers.add(new Driver("the outside", DriverKind.OUTSIDE));
                        case INOUT -> b.drivers.add(new Driver("the outside", DriverKind.OUTSIDE_SHARED));
                        case OUT -> {
                        }
                    }
                }
            }
        }
        for (Net n : module.nets()) {
            if (!widths.containsKey(n.name())) {
                declare(n.name(), n.width());
            }
        }
        for (Instance i : module.instances()) {
            instance(i);
        }
        for (String name : bits.keySet()) {
            netFindings(name);
        }
        findLoops();
        clockFindings();
        return summary();
    }

    private void declare(String name, int width) {
        widths.put(name, width);
        BitInfo[] b = new BitInfo[width];
        for (int i = 0; i < width; i++) {
            b[i] = new BitInfo();
        }
        bits.put(name, b);
    }

    private void report(DiagnosticCode code, Location where, String message) {
        out.add(Diagnostic.of(code, where, message));
    }

    // ---- names ----------------------------------------------------------------------------------------------

    private void checkNames() {
        Map<String, String> seen = new HashMap<>();
        List<String[]> declared = new ArrayList<>();
        for (Port p : module.ports()) {
            declared.add(new String[]{p.name(), p.direction() == Direction.INOUT ? "an inout port"
                    : p.direction() == Direction.IN ? "an input port" : "an output port"});
        }
        for (Net n : module.nets()) {
            declared.add(new String[]{n.name(), "a net"});
        }
        for (Instance i : module.instances()) {
            declared.add(new String[]{i.name(), "an instance"});
        }
        for (String[] d : declared) {
            Location where = Location.element(module.name(), d[0]);
            if (Names.isReserved(d[0])) {
                report(DiagnosticCode.NL012, where, "\"" + d[0] + "\" is reserved (" + (d[0].equals("X")
                        ? "X means \"unknown\"" : "Z means \"not driven\"") + "); choose another name, such as \""
                        + d[0].toLowerCase() + "\" or \"" + d[0].toLowerCase() + "_in\".");
            }
            String first = seen.putIfAbsent(d[0], d[1]);
            if (first != null) {
                report(DiagnosticCode.NL011, where, "\"" + d[0] + "\" is already the name of " + first
                        + " in this module; ports, nets and instances must all have different names.");
            }
        }
    }

    // ---- instances ------------------------------------------------------------------------------------------

    private Optional<Part> part(Instance i) {
        Optional<Primitive> prim = i.primitive();
        if (prim.isPresent()) {
            Primitive.Shape shape = prim.get().shape(i.params());
            for (Primitive.ParamProblem p : shape.problems()) {
                report(DiagnosticCode.NL020, Location.pin(module.name(), i.name(), p.param()), p.message());
            }
            return Optional.of(new Part(shape.pins(), prim.get().description() + " \"" + i.name() + "\"",
                    prim.get(), null));
        }
        Optional<Module> sub = modules.apply(i.type());
        if (sub.isPresent()) {
            for (var p : i.params()) {
                report(DiagnosticCode.NL020, Location.pin(module.name(), i.name(), p.name()), "\"" + i.name()
                        + "\" is a " + i.type() + ", which is a module; modules take no parameters (only primitives"
                        + " such as AND or DFF do). Remove \"" + p.name() + "\".");
            }
            List<Primitive.PinSpec> pins = new ArrayList<>();
            Set<String> names = new HashSet<>();
            for (Port p : sub.get().ports()) {
                if (names.add(p.name())) {
                    pins.add(new Primitive.PinSpec(p.name(), p.direction(), p.width(), false));
                }
            }
            return Optional.of(new Part(pins, "\"" + i.name() + "\" (a " + i.type() + ")", null, sub.get()));
        }
        String hint = Primitive.byName(i.type().toUpperCase()).map(p -> " Did you mean \"" + p.name()
                        + "\"? Primitive names are upper case.")
                .or(() -> Names.closest(i.type(), typeNames).map(s -> " Did you mean \"" + s + "\"?"))
                .orElse("");
        report(DiagnosticCode.NL013, Location.element(module.name(), i.name()), "unknown part type \""
                + i.type() + "\" for \"" + i.name() + "\"." + hint + " A type is a primitive ("
                + String.join(", ", Primitive.names()) + ") or a module defined in the document.");
        return Optional.empty();
    }

    private void instance(Instance i) {
        Optional<Part> partOpt = part(i);
        Map<String, List<Signal.Bit>> resolved = new LinkedHashMap<>();
        for (Connection c : i.connections()) {
            Location where = Location.pin(module.name(), i.name(), c.pin());
            boolean refsOk = checkRefs(c, where);
            if (partOpt.isEmpty()) {
                suppress(c.signal());
                continue;
            }
            Part part = partOpt.get();
            Optional<Primitive.PinSpec> spec = part.pins().stream().filter(p -> p.name().equals(c.pin())).findFirst();
            if (spec.isEmpty()) {
                report(DiagnosticCode.NL016, where, unknownPin(part, c.pin()));
                suppress(c.signal());
                continue;
            }
            if (!refsOk) {
                suppress(c.signal());
                continue;
            }
            List<Signal.Bit> b = c.signal().bits(widths::get);
            if (b.size() != spec.get().width()) {
                report(DiagnosticCode.NL019, where, widthMismatch(part, spec.get(), c.signal(), b.size()));
                suppress(c.signal());
                continue;
            }
            resolved.put(c.pin(), b);
            use(i, part, spec.get(), b, c.signal(), where);
        }
        if (partOpt.isEmpty()) {
            return;
        }
        Part part = partOpt.get();
        for (Primitive.PinSpec p : part.pins()) {
            if (p.direction() == Direction.IN && !p.optional() && i.connection(p.name()).isEmpty()) {
                report(DiagnosticCode.NL030, Location.pin(module.name(), i.name(), p.name()), unconnected(part, p));
            }
        }
        if (part.primitive() != null) {
            primitiveEdges(i, part.primitive(), resolved);
        } else {
            submoduleEdges(i, part.module(), resolved);
        }
    }

    private boolean checkRefs(Connection c, Location where) {
        boolean ok = true;
        for (Signal.Ref r : c.signal().refs()) {
            Integer w = widths.get(r.name());
            if (w == null) {
                List<String> declared = new ArrayList<>(widths.keySet());
                String hint = Names.closest(r.name(), declared).map(s -> " Did you mean \"" + s + "\"?").orElse("");
                report(DiagnosticCode.NL017, where, "\"" + r.name() + "\" is not a port or net of module \""
                        + module.name() + "\"." + hint + " Declare internal wires under \"nets\".");
                ok = false;
            } else if (!r.isWhole() && r.msb() >= w) {
                report(DiagnosticCode.NL018, where, "\"" + r + "\" is out of range: \"" + r.name() + "\" has "
                        + (w == 1 ? "only bit 0" : "bits " + (w - 1) + " down to 0") + ".");
                ok = false;
            }
        }
        return ok;
    }

    /** turns off floating/unused findings for the bits a broken connection names */
    private void suppress(Signal s) {
        for (Signal.Ref r : s.refs()) {
            BitInfo[] b = bits.get(r.name());
            if (b == null) {
                continue;
            }
            int lo = r.isWhole() ? 0 : Math.min(r.lsb(), b.length);
            int hi = r.isWhole() ? b.length - 1 : Math.min(r.msb(), b.length - 1);
            for (int k = lo; k <= hi; k++) {
                b[k].suppressed = true;
            }
        }
    }

    private void use(Instance i, Part part, Primitive.PinSpec spec, List<Signal.Bit> b, Signal signal,
                     Location where) {
        boolean constantReported = false;
        DriverKind kind = DriverKind.OUTPUT;
        if (spec.direction() == Direction.INOUT || part.primitive() == Primitive.TRISTATE) {
            kind = DriverKind.SHARED;
        }
        ModuleSummary summary = part.module() != null ? summaries.apply(part.module().name()) : ModuleSummary.NONE;
        for (int k = 0; k < b.size(); k++) {
            String label = i.name() + "." + spec.name() + (spec.width() > 1 ? "[" + k + "]" : "");
            if (b.get(k) instanceof Signal.NetBit nb) {
                BitInfo info = bits.get(nb.net())[nb.index()];
                if (spec.direction() != Direction.OUT) {
                    info.readers.add(label);
                }
                if (spec.direction() != Direction.IN) {
                    DriverKind k2 = kind;
                    if (part.module() != null && summary.tristate().contains(new PortBit(spec.name(), k))) {
                        k2 = DriverKind.SHARED;
                    }
                    info.drivers.add(new Driver(i.name() + "." + spec.name(), k2));
                }
                if (part.primitive() == Primitive.DFF && spec.name().equals("clk")) {
                    info.clockSinks.add(i.name() + ".clk");
                }
                if (part.module() != null && summary.clockInputs().contains(new PortBit(spec.name(), k))) {
                    info.clockSinks.add(label);
                }
            } else if (spec.direction() != Direction.IN && !constantReported) {
                constantReported = true;
                report(DiagnosticCode.NL023, where, (spec.direction() == Direction.OUT ? "output" : "inout") + " \""
                        + spec.name() + "\" of " + part.what() + " is connected to a constant in \"" + signal
                        + "\"; an output cannot drive a constant. Connect it to a net (use a CONST instance to drive"
                        + " a net with a constant).");
            }
        }
    }

    private String unknownPin(Part part, String pin) {
        List<String> names = part.pins().stream().map(Primitive.PinSpec::name).toList();
        String hint;
        if (part.primitive() != null && part.primitive().isMultiInputGate() && pin.matches("in[0-9]{1,2}")
                && Integer.parseInt(pin.substring(2)) < Primitive.MAX_INPUTS) {
            hint = " For more inputs, set the parameter \"inputs\" (e.g. \"params\": {\"inputs\": "
                    + (Integer.parseInt(pin.substring(2)) + 1) + "}).";
        } else {
            hint = Names.closest(pin, names).map(s -> " Did you mean \"" + s + "\"?").orElse("");
        }
        return part.what() + " has no pin \"" + pin + "\"; its pins are " + String.join(", ", names) + "." + hint;
    }

    private String widthMismatch(Part part, Primitive.PinSpec spec, Signal signal, int width) {
        String advice;
        if (width > spec.width() && spec.width() == 1 && signal instanceof Signal.Ref r && r.isWhole()) {
            advice = " Pick one bit, e.g. \"" + r.name() + "[0]\".";
        } else if (width > spec.width()) {
            advice = " Connect a slice of " + spec.width() + " bit" + (spec.width() == 1 ? "" : "s")
                    + " (e.g. \"name[" + (spec.width() - 1) + ":0]\").";
        } else {
            advice = " Use a wider net, or combine several with {a, b}.";
        }
        String pinWhat = part.module() != null ? "port" : "pin";
        String widthHint = part.primitive() != null && part.primitive() != Primitive.CONST
                ? " (set the parameter \"width\" to change the " + part.primitive().description() + "'s width)" : "";
        return pinWhat + " \"" + spec.name() + "\" of " + part.what() + " is " + bitsText(spec.width())
                + " wide, but \"" + signal + "\" is " + bitsText(width) + "." + advice + widthHint;
    }

    private static String bitsText(int n) {
        return n + (n == 1 ? " bit" : " bits");
    }

    private String unconnected(Part part, Primitive.PinSpec p) {
        if (part.primitive() == Primitive.DFF && p.name().equals("clk")) {
            return "the clock \"clk\" of " + part.what() + " is not connected, so the flip-flop never loads and keeps"
                    + " its initial value. Connect it to a clock input.";
        }
        String inside = part.module() != null ? " inside it" : "";
        return "input \"" + p.name() + "\" of " + part.what() + " is not connected, so it reads as X (unknown)"
                + inside + ". Connect it to a net, or to 0 or 1 if it should be constant.";
    }

    // ---- graph edges ----------------------------------------------------------------------------------------

    private void edge(Signal.Bit from, Signal.Bit to, String via) {
        if (from instanceof Signal.NetBit f && to instanceof Signal.NetBit t) {
            edges.computeIfAbsent(f, k -> new ArrayList<>()).add(new Edge(t, via));
        }
    }

    private void primitiveEdges(Instance i, Primitive p, Map<String, List<Signal.Bit>> resolved) {
        if (!p.isCombinational()) {
            return;
        }
        List<Signal.Bit> o = resolved.get("out");
        if (o == null) {
            return;
        }
        for (Map.Entry<String, List<Signal.Bit>> e : resolved.entrySet()) {
            if (e.getKey().equals("out")) {
                continue;
            }
            List<Signal.Bit> in = e.getValue();
            for (int k = 0; k < o.size(); k++) {
                if (e.getKey().equals("en")) {
                    edge(in.get(0), o.get(k), i.name());
                } else {
                    edge(in.get(k), o.get(k), i.name());
                }
            }
        }
    }

    private void submoduleEdges(Instance i, Module sub, Map<String, List<Signal.Bit>> resolved) {
        ModuleSummary s = summaries.apply(sub.name());
        for (Map.Entry<PortBit, List<PortBit>> path : s.paths().entrySet()) {
            List<Signal.Bit> from = resolved.get(path.getKey().port());
            if (from == null) {
                continue;
            }
            for (PortBit target : path.getValue()) {
                List<Signal.Bit> to = resolved.get(target.port());
                if (to != null) {
                    edge(from.get(path.getKey().bit()), to.get(target.bit()), i.name());
                }
            }
        }
    }

    // ---- per-net findings -----------------------------------------------------------------------------------

    private record Finding(DiagnosticCode code, String key, String message) {
    }

    private void netFindings(String name) {
        BitInfo[] b = bits.get(name);
        Port port = ports.get(name);
        Direction dir = port == null ? null : port.direction();
        List<List<Finding>> perBit = new ArrayList<>();
        for (BitInfo info : b) {
            perBit.add(findings(info, dir));
        }
        for (DiagnosticCode code : List.of(DiagnosticCode.NL022, DiagnosticCode.NL021, DiagnosticCode.NL033,
                DiagnosticCode.NL032, DiagnosticCode.NL031, DiagnosticCode.NL040)) {
            int k = 0;
            while (k < b.length) {
                Finding f = find(perBit.get(k), code);
                if (f == null) {
                    k++;
                    continue;
                }
                int start = k;
                while (k + 1 < b.length && f.equals(find(perBit.get(k + 1), code))) {
                    k++;
                }
                Location where = Location.element(module.name(), name);
                String shown = name;
                if (b.length > 1) {
                    where = where.bits(k, start);
                    if (start > 0 || k < b.length - 1) {
                        shown = name + (k == start ? "[" + k + "]" : "[" + k + ":" + start + "]");
                    }
                }
                report(code, where, f.message().replace("%NAME%", "\"" + shown + "\""));
                k++;
            }
        }
    }

    private static Finding find(List<Finding> list, DiagnosticCode code) {
        for (Finding f : list) {
            if (f.code() == code) {
                return f;
            }
        }
        return null;
    }

    private List<Finding> findings(BitInfo info, Direction dir) {
        List<Finding> f = new ArrayList<>();
        String what = dir == null ? "net" : dir == Direction.IN ? "input port" : dir == Direction.OUT
                ? "output port" : "inout port";
        List<Driver> inside = info.drivers.stream().filter(d -> !d.kind().outside).toList();
        long ordinary = info.drivers.stream().filter(d -> !d.kind().tristate).count();
        long shared = info.drivers.size() - ordinary;
        if (dir == Direction.IN && !inside.isEmpty()) {
            String by = labels(inside);
            f.add(new Finding(DiagnosticCode.NL022, by, "input port %NAME% is driven from inside the module by " + by
                    + ", but an input is driven from outside. Use a separate net, or change the port's \"dir\" to"
                    + " \"out\" (or \"inout\" for a shared bus)."));
        } else if (ordinary >= 2) {
            String by = labels(info.drivers);
            f.add(new Finding(DiagnosticCode.NL021, by, what + " %NAME% has " + info.drivers.size() + " drivers: "
                    + by + ". Outputs connected to one wire fight, and the wire reads as X whenever they disagree."
                    + " Keep one, or give each driver a TRISTATE buffer so that only one drives at a time."));
        } else if (ordinary == 1 && shared >= 1) {
            String by = labels(info.drivers);
            f.add(new Finding(DiagnosticCode.NL033, by, what + " %NAME% is driven by " + by + ": one of them always"
                    + " drives it, so whenever a tri-state driver is enabled too they fight and it reads as X."
                    + " Drive a shared net only through TRISTATE buffers."));
        }
        if (info.suppressed) {
            return f;
        }
        if (dir == Direction.OUT && info.drivers.isEmpty()) {
            f.add(new Finding(DiagnosticCode.NL032, "", "output port %NAME% is never driven, so it reads as Z (not"
                    + " driven) outside the module. Connect an instance output to it."));
        } else if (info.drivers.isEmpty() && !info.readers.isEmpty()) {
            String by = labels(info.readers.stream().map(r -> new Driver(r, DriverKind.OUTPUT)).toList());
            f.add(new Finding(DiagnosticCode.NL031, by, what + " %NAME% is read by " + by + " but nothing drives it,"
                    + " so it reads as X. Connect an output or an input port to it."));
        }
        if (info.readers.isEmpty() && dir != Direction.OUT && dir != Direction.INOUT) {
            if (dir == Direction.IN) {
                f.add(new Finding(DiagnosticCode.NL040, "in", "input port %NAME% is not used: nothing in the module"
                        + " reads it."));
            } else if (!info.drivers.isEmpty()) {
                String by = labels(info.drivers);
                f.add(new Finding(DiagnosticCode.NL040, by, "net %NAME% is driven by " + by + " but nothing reads"
                        + " it."));
            } else {
                f.add(new Finding(DiagnosticCode.NL040, "", "net %NAME% is not connected to anything."));
            }
        }
        return f;
    }

    /** "a.out, b.out and the outside", at most four names */
    private static String labels(List<Driver> drivers) {
        Set<String> names = new LinkedHashSet<>();
        for (Driver d : drivers) {
            names.add(d.label());
        }
        List<String> list = new ArrayList<>(names);
        if (list.size() > 4) {
            int more = list.size() - 3;
            list = new ArrayList<>(list.subList(0, 3));
            list.add(more + " more");
        }
        if (list.size() == 1) {
            return list.get(0);
        }
        return String.join(", ", list.subList(0, list.size() - 1)) + " and " + list.get(list.size() - 1);
    }

    // ---- combinational loops --------------------------------------------------------------------------------

    /** loop paths longer than this many nets and parts are shortened in messages */
    private static final int MAX_LOOP_SHOWN = 12;

    private void findLoops() {
        List<List<Signal.NetBit>> sccs = new Tarjan().run();
        Map<String, Integer> offsets = new HashMap<>(); // bit order of nets, for picking where a loop starts
        int offset = 0;
        for (Map.Entry<String, Integer> e : widths.entrySet()) {
            offsets.put(e.getKey(), offset);
            offset += e.getValue();
        }
        Set<String> reportedPaths = new HashSet<>();
        Map<String, Integer> similar = new LinkedHashMap<>();
        Map<String, Diagnostic> first = new LinkedHashMap<>();
        for (List<Signal.NetBit> scc : sccs) {
            Set<Signal.NetBit> members = new HashSet<>(scc);
            Signal.NetBit start = scc.stream().min((a, b) -> offsets.get(a.net()) + a.index() - offsets.get(b.net())
                    - b.index()).orElseThrow();
            List<Object> cycle = cycle(start, members);
            if (cycle == null) {
                continue;
            }
            StringBuilder path = new StringBuilder();
            StringBuilder via = new StringBuilder();
            int parts = cycle.size() / 2;
            for (int k = 0; k < cycle.size(); k++) {
                Object o = cycle.get(k);
                if (!(o instanceof Signal.NetBit)) {
                    via.append(o).append(' ');
                }
                // a long loop is shown by its beginning and its end
                if (k >= MAX_LOOP_SHOWN && k < cycle.size() - 3) {
                    if (k == MAX_LOOP_SHOWN) {
                        path.append(" \u2192 \u2026 (").append(parts).append(" parts in all)");
                    }
                    continue;
                }
                if (k > 0) {
                    path.append(" \u2192 ");
                }
                path.append(o instanceof Signal.NetBit nb ? (widths.get(nb.net()) == 1 ? nb.net() : nb.toString())
                        : o);
            }
            String key = via.toString();
            if (!reportedPaths.add(key)) {
                similar.merge(key, 1, Integer::sum);
                continue;
            }
            Location where = Location.element(module.name(), start.net());
            if (widths.get(start.net()) > 1) {
                where = where.bit(start.index());
            }
            first.put(key, Diagnostic.of(DiagnosticCode.NL034, where, "combinational loop: " + path + " (nets and the"
                    + " parts between them), with no flip-flop in the way. That is how latches are built; if you did"
                    + " not mean to build one, break the loop, because its value is X until something sets it and it"
                    + " may oscillate."));
        }
        for (Map.Entry<String, Diagnostic> e : first.entrySet()) {
            Diagnostic d = e.getValue();
            Integer more = similar.get(e.getKey());
            out.add(more == null ? d : Diagnostic.of(d.code(), d.location(), d.message()
                    + " The same loop exists on " + more + " other bit" + (more == 1 ? "" : "s") + "."));
        }
    }

    /** a shortest loop from {@code start} back to itself inside the component, alternating bits and part names */
    private List<Object> cycle(Signal.NetBit start, Set<Signal.NetBit> members) {
        Map<Signal.NetBit, Edge> parent = new HashMap<>();
        Map<Signal.NetBit, Signal.NetBit> from = new HashMap<>();
        Deque<Signal.NetBit> queue = new ArrayDeque<>();
        queue.add(start);
        Set<Signal.NetBit> seen = new HashSet<>();
        while (!queue.isEmpty()) {
            Signal.NetBit n = queue.poll();
            for (Edge e : edges.getOrDefault(n, List.of())) {
                if (!members.contains(e.to())) {
                    continue;
                }
                if (e.to().equals(start)) {
                    List<Object> path = new ArrayList<>();
                    path.add(start);
                    path.add(e.via());
                    Signal.NetBit cur = n;
                    while (!cur.equals(start)) {
                        path.add(cur);
                        path.add(parent.get(cur).via());
                        cur = from.get(cur);
                    }
                    path.add(start);
                    List<Object> forward = new ArrayList<>();
                    for (int k = path.size() - 1; k >= 0; k--) {
                        forward.add(path.get(k));
                    }
                    return forward;
                }
                if (seen.add(e.to())) {
                    parent.put(e.to(), e);
                    from.put(e.to(), n);
                    queue.add(e.to());
                }
            }
        }
        return null;
    }

    /** strongly connected components that contain a cycle (more than one bit, or a bit feeding itself) */
    private final class Tarjan {
        private final Map<Signal.NetBit, Integer> index = new HashMap<>();
        private final Map<Signal.NetBit, Integer> low = new HashMap<>();
        private final Deque<Signal.NetBit> stack = new ArrayDeque<>();
        private final Set<Signal.NetBit> onStack = new HashSet<>();
        private final List<List<Signal.NetBit>> result = new ArrayList<>();
        private int counter;

        List<List<Signal.NetBit>> run() {
            for (Signal.NetBit n : edges.keySet()) {
                if (!index.containsKey(n)) {
                    visit(n);
                }
            }
            return result;
        }

        /** iterative, so a long chain of gates cannot overflow the call stack */
        private void visit(Signal.NetBit root) {
            Deque<Signal.NetBit> work = new ArrayDeque<>(); // the depth-first path
            Deque<Integer> next = new ArrayDeque<>(); // per path entry: the next outgoing edge to look at
            enter(root);
            work.push(root);
            next.push(0);
            while (!work.isEmpty()) {
                Signal.NetBit n = work.peek();
                List<Edge> out = edges.getOrDefault(n, List.of());
                int k = next.pop();
                if (k < out.size()) {
                    next.push(k + 1);
                    Signal.NetBit to = out.get(k).to();
                    if (!index.containsKey(to)) {
                        enter(to);
                        work.push(to);
                        next.push(0);
                    } else if (onStack.contains(to)) {
                        low.put(n, Math.min(low.get(n), index.get(to)));
                    }
                    continue;
                }
                work.pop();
                if (!work.isEmpty()) {
                    Signal.NetBit parent = work.peek();
                    low.put(parent, Math.min(low.get(parent), low.get(n)));
                }
                if (low.get(n).equals(index.get(n))) {
                    List<Signal.NetBit> scc = new ArrayList<>();
                    Signal.NetBit m;
                    do {
                        m = stack.pop();
                        onStack.remove(m);
                        scc.add(m);
                    } while (!m.equals(n));
                    boolean selfLoop = out.stream().anyMatch(e -> e.to().equals(n));
                    if (scc.size() > 1 || selfLoop) {
                        result.add(scc);
                    }
                }
            }
        }

        private void enter(Signal.NetBit n) {
            index.put(n, counter);
            low.put(n, counter);
            counter++;
            stack.push(n);
            onStack.add(n);
        }
    }

    // ---- clocks ---------------------------------------------------------------------------------------------

    private void clockFindings() {
        for (Map.Entry<String, BitInfo[]> e : bits.entrySet()) {
            BitInfo[] b = e.getValue();
            for (int k = 0; k < b.length; k++) {
                List<Driver> logic = b[k].drivers.stream().filter(d -> !d.kind().outside).toList();
                if (b[k].clockSinks.isEmpty() || logic.isEmpty()) {
                    continue;
                }
                String net = b.length == 1 ? e.getKey() : e.getKey() + "[" + k + "]";
                Location where = Location.element(module.name(), e.getKey());
                if (b.length > 1) {
                    where = where.bit(k);
                }
                report(DiagnosticCode.NL041, where, "the clock " + labels(b[k].clockSinks.stream()
                        .map(s -> new Driver(s, DriverKind.OUTPUT)).toList()) + " comes from \"" + net
                        + "\", which is driven by " + labels(logic) + ", not straight from an input port. Flip-flops on"
                        + " this clock see their edge a little later than flip-flops on the original clock, so data"
                        + " passed between the two can be caught too late or too early. Prefer a write enable (the"
                        + " DFF's \"en\" pin) to gating a clock.");
            }
        }
    }

    // ---- summary --------------------------------------------------------------------------------------------

    private ModuleSummary summary() {
        Map<PortBit, List<PortBit>> paths = new LinkedHashMap<>();
        Set<PortBit> tristate = new HashSet<>();
        Set<PortBit> clockInputs = new HashSet<>();
        for (Port p : module.ports()) {
            if (ports.get(p.name()) != p) {
                continue;
            }
            BitInfo[] b = bits.get(p.name());
            for (int k = 0; k < p.width(); k++) {
                PortBit pb = new PortBit(p.name(), k);
                if (p.direction() != Direction.IN) {
                    List<Driver> inside = b[k].drivers.stream().filter(d -> !d.kind().outside).toList();
                    if (!inside.isEmpty() && inside.stream().allMatch(d -> d.kind().tristate)) {
                        tristate.add(pb);
                    }
                }
                if (p.direction() == Direction.IN && !b[k].clockSinks.isEmpty()) {
                    clockInputs.add(pb);
                }
                if (p.direction() != Direction.OUT) {
                    List<PortBit> reached = reach(new Signal.NetBit(p.name(), k));
                    if (!reached.isEmpty()) {
                        paths.put(pb, reached);
                    }
                }
            }
        }
        return new ModuleSummary(paths, tristate, clockInputs);
    }

    /** the output and inout port bits reachable from {@code start} through combinational parts */
    private List<PortBit> reach(Signal.NetBit start) {
        Set<Signal.NetBit> seen = new HashSet<>();
        Deque<Signal.NetBit> queue = new ArrayDeque<>();
        queue.add(start);
        seen.add(start);
        List<PortBit> found = new ArrayList<>();
        while (!queue.isEmpty()) {
            Signal.NetBit n = queue.poll();
            for (Edge e : edges.getOrDefault(n, List.of())) {
                if (seen.add(e.to())) {
                    queue.add(e.to());
                    Port p = ports.get(e.to().net());
                    if (p != null && p.direction() != Direction.IN) {
                        found.add(new PortBit(p.name(), e.to().index()));
                    }
                }
            }
        }
        return found;
    }
}
