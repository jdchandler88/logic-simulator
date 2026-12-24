package com.darchan.lesson;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * How a lesson decides whether a circuit is right: a truth table, a list of test vectors, or a comparison with a
 * reference netlist. Every kind may name a {@link Reference}: it generates exhaustive truth tables, is what a
 * {@code reference} check compares against, and implements the module the lesson unlocks for later lessons.
 */
public sealed interface Check permits Check.TruthTable, Check.Vectors, Check.Compare {

    /** the reference netlist, if the check has one */
    Optional<Reference> reference();

    /** the name of the kind in lesson documents */
    String kind();

    /**
     * A combinational truth table: each row sets every input and lists the expected outputs. With {@code exhaustive}
     * the rows are every combination of the inputs, with outputs computed by the reference.
     *
     * @param inputs     input columns, in order (empty: the interface's inputs)
     * @param outputs    output columns, in order (empty: the interface's outputs)
     * @param rows       one value per input column, then one per output column; empty when exhaustive
     * @param exhaustive true for every input combination, computed from the reference
     */
    record TruthTable(List<String> inputs, List<String> outputs, List<List<Value>> rows, boolean exhaustive,
                      Optional<Reference> reference) implements Check {
        public TruthTable {
            inputs = List.copyOf(inputs);
            outputs = List.copyOf(outputs);
            rows = rows.stream().map(List::copyOf).toList();
            Objects.requireNonNull(reference, "reference");
        }

        @Override
        public String kind() {
            return "truth_table";
        }
    }

    /** Test vectors, for sequential (and combinational) circuits: steps run in order on one circuit. */
    record Vectors(List<Step> steps, Optional<Reference> reference) implements Check {
        public Vectors {
            steps = List.copyOf(steps);
            Objects.requireNonNull(reference, "reference");
        }

        @Override
        public String kind() {
            return "vectors";
        }
    }

    /**
     * Runs the reference and the learner's circuit side by side (in lockstep) on the same inputs and compares every
     * output after every step.
     */
    record Compare(Reference referenceNetlist, Stimulus stimulus) implements Check {
        public Compare {
            Objects.requireNonNull(referenceNetlist, "referenceNetlist");
            Objects.requireNonNull(stimulus, "stimulus");
        }

        @Override
        public Optional<Reference> reference() {
            return Optional.of(referenceNetlist);
        }

        @Override
        public String kind() {
            return "reference";
        }
    }

    /**
     * One test-vector step: drive some inputs (the others keep their values), optionally run one clock cycle, then
     * compare some outputs.
     *
     * @param set    inputs to drive, in order
     * @param tick   true to run one cycle of the lesson's clock (rising then falling edge) after driving the inputs
     * @param expect expected outputs, in order
     */
    record Step(List<Assignment> set, boolean tick, List<Assignment> expect) {
        public Step {
            set = List.copyOf(set);
            expect = List.copyOf(expect);
        }
    }

    /** a port and a value */
    record Assignment(String port, Value value) {
        public Assignment {
            Objects.requireNonNull(port, "port");
            Objects.requireNonNull(value, "value");
        }
    }

    /** The inputs a {@code reference} check applies. */
    sealed interface Stimulus permits Exhaustive, Random {
    }

    /** every combination of the inputs once, counting up, the first input most significant */
    record Exhaustive() implements Stimulus {
    }

    /**
     * {@code steps} steps of pseudo-random inputs from a SplitMix64 generator started at {@code seed}
     * ({@code docs/LESSON_FORMAT.md}, section 7.4): the same seed gives the same inputs in every implementation.
     */
    record Random(long seed, int steps) implements Stimulus {
    }
}
