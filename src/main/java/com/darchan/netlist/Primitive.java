package com.darchan.netlist;

import com.darchan.netlist.json.JsonValue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The built-in parts every engine implements. Everything bigger (adders, registers, ALUs) is a module made of these.
 * Pins, parameters and four-valued behaviour are specified in {@code docs/NETLIST_FORMAT.md}; in short:
 *
 * <table>
 *   <caption>Primitives</caption>
 *   <tr><th>type</th><th>parameters</th><th>pins</th></tr>
 *   <tr><td>NOT, BUF</td><td>width = 1</td><td>in[W] &rarr; out[W]</td></tr>
 *   <tr><td>AND, OR, NAND, NOR, XOR, XNOR</td><td>inputs = 2, width = 1</td>
 *       <td>in0[W] .. in{inputs-1}[W] &rarr; out[W], bit by bit</td></tr>
 *   <tr><td>TRISTATE</td><td>width = 1</td><td>in[W], en &rarr; out[W] (Z while en is 0)</td></tr>
 *   <tr><td>DFF</td><td>width = 1, init = "0"</td><td>d[W], clk, en (optional) &rarr; q[W]</td></tr>
 *   <tr><td>CONST</td><td>value (required, e.g. "0b0101")</td><td>&rarr; out[digits of value]</td></tr>
 * </table>
 */
public enum Primitive {

    NOT("NOT gate"),
    BUF("buffer"),
    AND("AND gate"),
    OR("OR gate"),
    NAND("NAND gate"),
    NOR("NOR gate"),
    XOR("XOR gate"),
    XNOR("XNOR gate"),
    TRISTATE("tri-state buffer"),
    DFF("D flip-flop"),
    CONST("constant");

    /** most inputs of a gate */
    public static final int MAX_INPUTS = 64;

    private final String description;

    Primitive(String description) {
        this.description = description;
    }

    /** words for messages: "AND gate", "D flip-flop" ... */
    public String description() {
        return description;
    }

    /** the description with "a" or "an": "an AND gate", "a D flip-flop" */
    public String withArticle() {
        return ("AEIOUX".indexOf(description.charAt(0)) >= 0 ? "an " : "a ") + description;
    }

    /** the primitive called {@code type} (exact, upper case) */
    public static Optional<Primitive> byName(String type) {
        for (Primitive p : values()) {
            if (p.name().equals(type)) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }

    /** true for AND, OR, NAND, NOR, XOR and XNOR (the gates with an {@code inputs} parameter) */
    public boolean isMultiInputGate() {
        return this == AND || this == OR || this == NAND || this == NOR || this == XOR || this == XNOR;
    }

    /** true for everything except DFF and CONST: outputs follow inputs without a clock */
    public boolean isCombinational() {
        return this != DFF && this != CONST;
    }

    /** the parameter names this primitive accepts */
    public List<String> parameterNames() {
        return switch (this) {
            case NOT, BUF, TRISTATE -> List.of("width");
            case AND, OR, NAND, NOR, XOR, XNOR -> List.of("width", "inputs");
            case DFF -> List.of("width", "init");
            case CONST -> List.of("value");
        };
    }

    /** One pin of a primitive. */
    public record PinSpec(String name, Direction direction, int width, boolean optional) {
    }

    /** A problem with one parameter of an instance. */
    public record ParamProblem(String param, String message) {
    }

    /**
     * The resolved shape of one instance: its parameters (defaults filled in) and pins.
     *
     * @param width    bits per data pin (for CONST, the width of {@code value})
     * @param inputs   number of data inputs ({@code in0} ...) of a multi-input gate, else 1
     * @param init     DFF initial value, {@code width} binary digits, most significant first; else empty
     * @param value    CONST value, binary digits, most significant first; else empty
     * @param pins     the pins, inputs first
     * @param problems what was wrong with the parameters (defaults were used instead); empty if nothing
     */
    public record Shape(int width, int inputs, String init, String value, List<PinSpec> pins,
                        List<ParamProblem> problems) {

        public Shape {
            pins = List.copyOf(pins);
            problems = List.copyOf(problems);
        }

        public Optional<PinSpec> pin(String name) {
            return pins.stream().filter(p -> p.name().equals(name)).findFirst();
        }

        /** {@code value} or {@code init} bit {@code i} (0 = least significant) */
        public static boolean digit(String digits, int i) {
            return digits.charAt(digits.length() - 1 - i) == '1';
        }
    }

    /**
     * Resolves the parameters of an instance of this primitive. Bad parameters are reported in
     * {@link Shape#problems()} and replaced by their defaults, so the pins are always usable.
     */
    public Shape shape(List<Param> params) {
        List<ParamProblem> problems = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Param p : params) {
            if (!parameterNames().contains(p.name())) {
                String hint = Names.closest(p.name(), parameterNames()).map(s -> " Did you mean \"" + s + "\"?")
                        .orElse("");
                problems.add(new ParamProblem(p.name(), withArticle() + " has no parameter \"" + p.name()
                        + "\"; its parameters are " + String.join(", ", parameterNames()) + "." + hint));
            }
            if (!seen.add(p.name())) {
                problems.add(new ParamProblem(p.name(), "parameter \"" + p.name() + "\" is given twice."));
            }
        }
        int width = 1;
        int inputs = 1;
        String init = "";
        String value = "";
        if (this == CONST) {
            Optional<Param> v = find(params, "value");
            value = "0";
            if (v.isEmpty()) {
                problems.add(new ParamProblem("value", "a constant needs a \"value\" parameter, e.g. \"value\": \"1\""
                        + " or \"value\": \"0b0101\" (binary digits, most significant first)."));
            } else {
                Optional<String> digits = literal(v.get(), problems);
                if (digits.isPresent() && digits.get().length() > Netlist.MAX_WIDTH) {
                    problems.add(new ParamProblem("value", "a constant has at most " + Netlist.MAX_WIDTH
                            + " bits, but \"" + text(v.get()) + "\" has " + digits.get().length() + "."));
                } else if (digits.isPresent()) {
                    value = digits.get();
                }
            }
            width = value.length();
        } else {
            width = intParam(params, "width", 1, 1, Netlist.MAX_WIDTH, problems);
        }
        if (isMultiInputGate()) {
            inputs = intParam(params, "inputs", 2, 2, MAX_INPUTS, problems);
        }
        if (this == DFF) {
            init = "0".repeat(width);
            Optional<Param> p = find(params, "init");
            if (p.isPresent()) {
                Optional<String> digits = literal(p.get(), problems);
                if (digits.isPresent() && digits.get().length() == 1) {
                    init = digits.get().repeat(width);
                } else if (digits.isPresent() && digits.get().length() == width) {
                    init = digits.get();
                } else if (digits.isPresent()) {
                    problems.add(new ParamProblem("init", "the initial value \"" + text(p.get()) + "\" has "
                            + digits.get().length() + " bits but the flip-flop is " + width + " bits wide; give "
                            + width + " binary digits, or \"0\" or \"1\" for all bits."));
                }
            }
        }
        return new Shape(width, inputs, init, value, pins(width, inputs), problems);
    }

    private List<PinSpec> pins(int width, int inputs) {
        List<PinSpec> pins = new ArrayList<>();
        switch (this) {
            case NOT, BUF -> pins.add(new PinSpec("in", Direction.IN, width, false));
            case AND, OR, NAND, NOR, XOR, XNOR -> {
                for (int i = 0; i < inputs; i++) {
                    pins.add(new PinSpec("in" + i, Direction.IN, width, false));
                }
            }
            case TRISTATE -> {
                pins.add(new PinSpec("in", Direction.IN, width, false));
                pins.add(new PinSpec("en", Direction.IN, 1, false));
            }
            case DFF -> {
                pins.add(new PinSpec("d", Direction.IN, width, false));
                pins.add(new PinSpec("clk", Direction.IN, 1, false));
                pins.add(new PinSpec("en", Direction.IN, 1, true));
            }
            case CONST -> {
            }
        }
        pins.add(new PinSpec(this == DFF ? "q" : "out", Direction.OUT, width, false));
        return pins;
    }

    private static Optional<Param> find(List<Param> params, String name) {
        return params.stream().filter(p -> p.name().equals(name)).findFirst();
    }

    private int intParam(List<Param> params, String name, int dflt, int min, int max, List<ParamProblem> problems) {
        Optional<Param> p = find(params, name);
        if (p.isEmpty()) {
            return dflt;
        }
        Optional<Long> v = p.get().value() instanceof JsonValue.Num n ? n.asLong() : Optional.empty();
        if (v.isEmpty() || v.get() < min || v.get() > max) {
            problems.add(new ParamProblem(name, "\"" + name + "\" of " + withArticle() + " must be a whole number"
                    + " from " + min + " to " + max + ", not " + text(p.get()) + "."));
            return dflt;
        }
        return v.get().intValue();
    }

    /** the binary digits of a literal parameter ("1", "0b0101"), or a problem */
    private static Optional<String> literal(Param p, List<ParamProblem> problems) {
        if (p.value() instanceof JsonValue.Str s) {
            try {
                if (Signal.parse(s.value()) instanceof Signal.Literal l) {
                    return Optional.of(l.digits());
                }
            } catch (IllegalArgumentException e) {
                // reported below
            }
        }
        problems.add(new ParamProblem(p.name(), "\"" + p.name() + "\" must be a string of binary digits such as"
                + " \"1\" or \"0b0101\" (most significant first), not " + text(p) + "."));
        return Optional.empty();
    }

    private static String text(Param p) {
        return p.value() instanceof JsonValue.Str s ? "\"" + s.value() + "\"" : ((JsonValue.Num) p.value()).text();
    }

    /** every primitive name, for "did you mean" hints */
    public static List<String> names() {
        return Arrays.stream(values()).map(Enum::name).toList();
    }
}
