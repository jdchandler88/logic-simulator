package com.darchan.lesson.check;

/** The stages of a check, in order. A check stops at the first stage that finds an error. */
public enum Stage {

    /** reading the solution file as a netlist document */
    READ,
    /** netlist validation (the circuit can be simulated) */
    VALIDATE,
    /** the top module has the lesson's ports */
    INTERFACE,
    /** only allowed parts, no more than allowed */
    PARTS,
    /** building the circuit on the simulator (it settles) */
    ELABORATE,
    /** the lesson's truth table, test vectors or reference comparison */
    CHECK;

    /** lower-case name, as in the JSON result */
    public String json() {
        return name().toLowerCase();
    }
}
