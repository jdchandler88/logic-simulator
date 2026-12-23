package com.darchan.netlist.elaborate;

import com.darchan.physical.logic.XorGate;
import com.darchan.physical.signal.IBus;
import com.darchan.physical.signal.ILogicUnit;
import com.darchan.physical.signal.IRange;
import com.darchan.physical.signal.LogicValue;

/** The netlist {@code XNOR} primitive: the inverted {@link XorGate} (even parity), X if any input is Z or X. */
final class XnorUnit implements ILogicUnit {

    private final XorGate xor = new XorGate();

    @Override
    public LogicValue evaluateValue(IBus inputBus) {
        return xor.evaluateValue(inputBus).not();
    }

    @Override
    public boolean evaluate(IBus inputBus) {
        return evaluateValue(inputBus) == LogicValue.ONE;
    }

    @Override
    public IRange getAllowedInputBusWidth() {
        return xor.getAllowedInputBusWidth();
    }
}
