package com.darchan.lesson.check;

import com.darchan.lesson.Check;
import com.darchan.lesson.LessonInterface;
import com.darchan.lesson.Value;
import com.darchan.netlist.Port;
import com.darchan.netlist.elaborate.NetlistCircuit;
import com.darchan.physical.probe.ClockedTarget;
import com.darchan.physical.probe.ProbeSet;
import com.darchan.physical.signal.Clock;
import com.darchan.physical.signal.IClock;

import java.util.ArrayList;
import java.util.List;

/**
 * A test bench around an elaborated circuit with a lesson's interface: drives inputs, runs clock cycles, reads
 * outputs as lesson {@link Value}s.
 */
final class Bench {

    final NetlistCircuit circuit;
    final LessonInterface iface;
    /** the lesson's clock in this circuit, or null if the lesson has none */
    final IClock clock;
    private int cycles;

    Bench(NetlistCircuit circuit, LessonInterface iface) {
        this.circuit = circuit;
        this.iface = iface;
        this.clock = iface.clock().map(name -> circuit.clocks().contains(name) ? circuit.clock(name)
                : new InputClock(circuit, name)).orElse(null);
    }

    void set(List<Check.Assignment> inputs) {
        for (Check.Assignment a : inputs) {
            circuit.set(a.port(), a.value().digits());
        }
    }

    /** settles, then runs a clock cycle (rising and falling edge) if {@code tick} */
    void step(boolean tick) {
        circuit.settle();
        if (tick) {
            clock.tick();
            clock.tick();
            cycles++;
        }
    }

    /** clock cycles run */
    int cycles() {
        return cycles;
    }

    Value read(String port) {
        return new Value(circuit.read(port).bits().toUpperCase());
    }

    /** every output, in interface order */
    List<Value> outputs() {
        List<Value> out = new ArrayList<>();
        for (Port p : iface.outputs()) {
            out.add(read(p.name()));
        }
        return out;
    }

    /** every input (not the clock), in interface order */
    List<Value> inputs() {
        List<Value> out = new ArrayList<>();
        for (Port p : iface.inputs()) {
            out.add(read(p.name()));
        }
        return out;
    }

    /**
     * This circuit as a {@link ClockedTarget} whose snapshots hold the outputs: one step applies the stimulus, settles
     * and runs one cycle of the lesson's clock (of a free-standing clock for a lesson without one).
     */
    ClockedTarget target(ClockedTarget.Stimulus stimulus) {
        IClock clk = clock != null ? clock : new Clock(circuit.simulator(), false);
        ProbeSet probes = circuit.probes(iface.outputs().stream().map(Port::name).toArray(String[]::new));
        ClockedTarget t = new ClockedTarget("lesson", clk, probes);
        for (Port p : iface.inputs()) {
            t.addInputs(p.name(), circuit.bus(p.name()));
        }
        t.setStimulus(stimulus);
        return t;
    }

    /** the snapshot field of an output */
    String field(String port) {
        return circuit.probeName(port);
    }
}
