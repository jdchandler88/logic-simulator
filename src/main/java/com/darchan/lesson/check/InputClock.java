package com.darchan.lesson.check;

import com.darchan.netlist.elaborate.NetlistCircuit;
import com.darchan.physical.signal.IClock;
import com.darchan.physical.signal.ISignalChangeListener;
import com.darchan.physical.signal.LogicValue;
import com.darchan.physical.signal.SimpleSignal;

/**
 * The lesson's clock when the circuit does not use it as a netlist clock (it is not wired straight to flip-flops,
 * e.g. a latch built from gates): an ordinary input, driven low at first and toggled by {@link #tick()}.
 */
final class InputClock implements IClock {

    private final NetlistCircuit circuit;
    private final SimpleSignal signal;
    private final String port;

    InputClock(NetlistCircuit circuit, String port) {
        this.circuit = circuit;
        this.port = port;
        this.signal = (SimpleSignal) circuit.bus(port).getSignal(0);
        circuit.set(port, 0);
        circuit.settle();
    }

    @Override
    public void tick() {
        circuit.set(port, signal.getValue() == LogicValue.ONE ? 0 : 1);
        circuit.settle();
    }

    @Override
    public boolean isOn() {
        return signal.isOn();
    }

    @Override
    public LogicValue getValue() {
        return signal.getValue();
    }

    @Override
    public void addSignalChangeListener(ISignalChangeListener listener) {
        signal.addSignalChangeListener(listener);
    }

    @Override
    public void removeSignalChangeListener(ISignalChangeListener listener) {
        signal.removeSignalChangeListener(listener);
    }
}
