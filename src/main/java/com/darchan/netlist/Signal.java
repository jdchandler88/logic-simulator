package com.darchan.netlist;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.ToIntFunction;

/**
 * What a pin is connected to: a net or port (whole, one bit, or a slice), a constant, or a concatenation of those.
 *
 * <pre>
 *   signal  = part | "{" part { "," part } "}"
 *   part    = name | name "[" index "]" | name "[" msb ":" lsb "]" | literal
 *   literal = "0" | "1" | "0b" binary-digit { binary-digit | "_" }
 * </pre>
 * Bit 0 is the least significant bit. A slice {@code a[7:4]} is written most significant bit first and needs
 * {@code msb >= lsb}. A literal is written most significant bit first and is as wide as its digits ({@code 0b0010}
 * is 4 bits; {@code _} only separates digits). A concatenation lists its parts most significant first, as in
 * Verilog: {@code {a, b}} has {@code b} in the low bits. Whitespace between tokens is ignored; {@link #toString()}
 * gives the canonical spelling ({@code {a, b[3:0], 0b01}}, single-bit literals as {@code 0}/{@code 1}).
 */
public sealed interface Signal permits Signal.Ref, Signal.Literal, Signal.Concat {

    /**
     * The bits this signal stands for, least significant first.
     *
     * @param widthOf width of a declared net or port
     */
    List<Bit> bits(ToIntFunction<String> widthOf);

    /** One bit of a signal: a bit of a net, or a constant. */
    sealed interface Bit permits NetBit, ConstBit {
    }

    /** bit {@code index} of net or port {@code net} */
    record NetBit(String net, int index) implements Bit {
        @Override
        public String toString() {
            return net + "[" + index + "]";
        }
    }

    /** a constant 0 or 1 */
    record ConstBit(boolean one) implements Bit {
        @Override
        public String toString() {
            return one ? "1" : "0";
        }
    }

    /**
     * A net or port, whole ({@code msb} and {@code lsb} null), one bit ({@code msb == lsb}) or a slice.
     */
    record Ref(String name, Integer msb, Integer lsb) implements Signal {

        public Ref {
            Objects.requireNonNull(name, "name");
            if ((msb == null) != (lsb == null)) {
                throw new IllegalArgumentException("give both msb and lsb, or neither");
            }
            if (msb != null && (lsb < 0 || msb < lsb)) {
                throw new IllegalArgumentException("a slice needs msb >= lsb >= 0: [" + msb + ":" + lsb + "]");
            }
        }

        public static Ref whole(String name) {
            return new Ref(name, null, null);
        }

        public static Ref bit(String name, int index) {
            return new Ref(name, index, index);
        }

        public boolean isWhole() {
            return msb == null;
        }

        @Override
        public List<Bit> bits(ToIntFunction<String> widthOf) {
            int lo = isWhole() ? 0 : lsb;
            int hi = isWhole() ? widthOf.applyAsInt(name) - 1 : msb;
            List<Bit> out = new ArrayList<>();
            for (int i = lo; i <= hi; i++) {
                out.add(new NetBit(name, i));
            }
            return out;
        }

        @Override
        public String toString() {
            if (isWhole()) {
                return name;
            }
            return msb.equals(lsb) ? name + "[" + msb + "]" : name + "[" + msb + ":" + lsb + "]";
        }
    }

    /** A constant, most significant bit first: {@code "0101"}. */
    record Literal(String digits) implements Signal {

        public Literal {
            Objects.requireNonNull(digits, "digits");
            if (digits.isEmpty() || !digits.matches("[01]+")) {
                throw new IllegalArgumentException("a literal is one or more binary digits: '" + digits + "'");
            }
        }

        public int width() {
            return digits.length();
        }

        /** bit {@code i} (0 = least significant) */
        public boolean bit(int i) {
            return digits.charAt(digits.length() - 1 - i) == '1';
        }

        @Override
        public List<Bit> bits(ToIntFunction<String> widthOf) {
            List<Bit> out = new ArrayList<>();
            for (int i = 0; i < digits.length(); i++) {
                out.add(new ConstBit(bit(i)));
            }
            return out;
        }

        @Override
        public String toString() {
            return digits.length() == 1 ? digits : "0b" + digits;
        }
    }

    /** Two or more parts, most significant first (none of them a concatenation). */
    record Concat(List<Signal> parts) implements Signal {

        public Concat {
            parts = List.copyOf(parts);
            if (parts.size() < 2) {
                throw new IllegalArgumentException("a concatenation has at least two parts");
            }
            for (Signal p : parts) {
                if (p instanceof Concat) {
                    throw new IllegalArgumentException("concatenations do not nest");
                }
            }
        }

        @Override
        public List<Bit> bits(ToIntFunction<String> widthOf) {
            List<Bit> out = new ArrayList<>();
            for (int i = parts.size() - 1; i >= 0; i--) {
                out.addAll(parts.get(i).bits(widthOf));
            }
            return out;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder("{");
            for (int i = 0; i < parts.size(); i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(parts.get(i));
            }
            return sb.append('}').toString();
        }
    }

    /** the nets and ports this signal names, in order of appearance (with repeats) */
    default List<Ref> refs() {
        List<Ref> out = new ArrayList<>();
        switch (this) {
            case Ref r -> out.add(r);
            case Literal ignored -> {
            }
            case Concat c -> {
                for (Signal p : c.parts()) {
                    if (p instanceof Ref r) {
                        out.add(r);
                    }
                }
            }
        }
        return out;
    }

    /**
     * Parses the textual form described in the class comment.
     *
     * @throws SignalSyntaxException if it is malformed
     */
    static Signal parse(String text) {
        return new SignalParser(text).parse();
    }

    /** a malformed signal expression; {@link #column()} is 1-based */
    final class SignalSyntaxException extends IllegalArgumentException {

        private final String text;
        private final int column;

        SignalSyntaxException(String text, int column, String detail) {
            super(detail);
            this.text = text;
            this.column = column;
        }

        /** the expression that failed to parse */
        public String text() {
            return text;
        }

        public int column() {
            return column;
        }
    }
}
