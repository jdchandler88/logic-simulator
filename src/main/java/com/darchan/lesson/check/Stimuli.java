package com.darchan.lesson.check;

import com.darchan.lesson.Check;
import com.darchan.lesson.Value;
import com.darchan.netlist.Port;

import java.util.ArrayList;
import java.util.List;

/**
 * The input sequences of {@code exhaustive} and seeded random checks, exactly as {@code docs/LESSON_FORMAT.md}
 * (section 7.4) specifies them, so that every implementation applies the same inputs.
 */
public final class Stimuli {

    private Stimuli() {
    }

    /**
     * Every combination of the inputs once: step {@code k} (from 0) applies the number {@code k}, split into the
     * inputs with the first input in the most significant bits.
     */
    public static List<List<Check.Assignment>> exhaustive(List<Port> inputs) {
        int bits = inputs.stream().mapToInt(Port::width).sum();
        if (bits > 30) {
            throw new IllegalArgumentException("too many input bits for an exhaustive check: " + bits);
        }
        List<List<Check.Assignment>> steps = new ArrayList<>();
        for (long k = 0; k < 1L << bits; k++) {
            Check.Assignment[] step = new Check.Assignment[inputs.size()];
            int offset = 0;
            for (int i = inputs.size() - 1; i >= 0; i--) {
                Port p = inputs.get(i);
                step[i] = new Check.Assignment(p.name(), Value.of(k >>> offset, p.width()));
                offset += p.width();
            }
            steps.add(List.of(step));
        }
        return steps;
    }

    /**
     * {@code steps} steps of random inputs: for each step, for each input in order, the next SplitMix64 number with
     * all but the input's width low bits cleared.
     */
    public static List<List<Check.Assignment>> random(List<Port> inputs, long seed, int steps) {
        SplitMix64 rng = new SplitMix64(seed);
        List<List<Check.Assignment>> out = new ArrayList<>();
        for (int s = 0; s < steps; s++) {
            List<Check.Assignment> step = new ArrayList<>();
            for (Port p : inputs) {
                step.add(new Check.Assignment(p.name(), Value.of(rng.next(), p.width())));
            }
            out.add(step);
        }
        return out;
    }

    /** The SplitMix64 generator (Steele, Lea and Flood, 2014): small, fast and easy to reproduce in any language. */
    public static final class SplitMix64 {
        private long state;

        public SplitMix64(long seed) {
            this.state = seed;
        }

        /** the next 64-bit number */
        public long next() {
            state += 0x9E3779B97F4A7C15L;
            long z = state;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            return z ^ (z >>> 31);
        }
    }
}
