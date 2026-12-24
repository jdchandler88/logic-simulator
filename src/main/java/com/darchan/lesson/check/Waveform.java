package com.darchan.lesson.check;

import com.darchan.lesson.Value;
import com.darchan.netlist.Direction;

import java.util.List;
import java.util.Objects;

/**
 * The last few steps up to a failure: the value of every input and output at the end of each step, and what each
 * output was expected to be.
 *
 * @param steps   step numbers, oldest first
 * @param ticks   for a lesson with a clock, whether each step ran a clock cycle; empty otherwise
 * @param signals inputs then outputs, in interface order
 */
public record Waveform(List<Integer> steps, List<Boolean> ticks, List<Signal> signals) {

    /**
     * One signal's values, one per step.
     *
     * @param expected for an output, the expected value per step ({@code -} where nothing was expected); empty for an
     *                 input
     */
    public record Signal(String name, Direction direction, List<Value> values, List<Value> expected) {
        public Signal {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(direction, "direction");
            values = List.copyOf(values);
            expected = List.copyOf(expected);
        }
    }

    public Waveform {
        steps = List.copyOf(steps);
        ticks = List.copyOf(ticks);
        signals = List.copyOf(signals);
    }
}
