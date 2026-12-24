package com.darchan.netlist.validate;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a parent module needs to know about a submodule without looking inside it again.
 *
 * @param paths       combinational paths through the module: for an input (or inout) port bit, the output (or inout)
 *                    port bits it reaches without passing a flip-flop. Used to find loops that pass through
 *                    submodules.
 * @param tristate    output port bits whose every driver inside the module is a tri-state driver, so that several
 *                    instances of the module may share a net through them
 * @param clockInputs input port bits that reach the clock pin of a flip-flop through nothing but connections
 */
record ModuleSummary(Map<PortBit, List<PortBit>> paths, Set<PortBit> tristate, Set<PortBit> clockInputs) {

    /** what a parent assumes about a module that could not be analysed (unknown or recursive) */
    static final ModuleSummary NONE = new ModuleSummary(Map.of(), Set.of(), Set.of());

    /** one bit of a port */
    record PortBit(String port, int bit) {
    }
}
