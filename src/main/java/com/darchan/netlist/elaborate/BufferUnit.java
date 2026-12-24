package com.darchan.netlist.elaborate;

import com.darchan.physical.signal.IBus;
import com.darchan.physical.signal.ILogicUnit;
import com.darchan.physical.signal.IRange;
import com.darchan.physical.signal.LogicValue;
import com.darchan.physical.signal.SimpleRange;

/** The netlist {@code BUF} primitive: copies its single input, with Z and X giving X. */
final class BufferUnit implements ILogicUnit {

    private static final IRange ONE_INPUT = new SimpleRange(1, 1);

    @Override
    public LogicValue evaluateValue(IBus inputBus) {
        LogicValue v = inputBus.getSignal(0).getValue();
        return v.isKnown() ? v : LogicValue.X;
    }

    @Override
    public boolean evaluate(IBus inputBus) {
        return evaluateValue(inputBus) == LogicValue.ONE;
    }

    @Override
    public IRange getAllowedInputBusWidth() {
        return ONE_INPUT;
    }
}
