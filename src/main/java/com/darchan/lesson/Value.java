package com.darchan.lesson;

import java.util.Objects;

/**
 * A value in a lesson: an input to drive or an expected output, one digit per bit, most significant first, in the
 * netlist literal syntax extended with the levels {@code X} (unknown) and {@code Z} (floating) and, for expected
 * values, {@code -} (don't care). Written {@code "0"}, {@code "1"}, {@code "X"}, {@code "Z"}, {@code "-"} for one
 * digit, or {@code "0b"} and digits ({@code "0b01X-"}, {@code _} separates digits). A value has either one digit per
 * bit of its port or a single digit, which stands for every bit (as a DFF's {@code init}).
 *
 * @param digits {@code 0 1 X Z -}, most significant first, 1 to 64 of them
 */
public record Value(String digits) {

    /** most digits in a value (the widest port) */
    public static final int MAX_DIGITS = 64;

    public Value {
        Objects.requireNonNull(digits, "digits");
        if (digits.isEmpty() || digits.length() > MAX_DIGITS || !digits.matches("[01XZ-]+")) {
            throw new IllegalArgumentException("a value is 1 to " + MAX_DIGITS + " digits 0, 1, X, Z or -: '" + digits
                    + "'");
        }
    }

    /**
     * Parses {@code 0 1 X Z -} (one digit, either case for X and Z) or {@code 0b} followed by digits and {@code _}
     * separators (not first).
     *
     * @throws IllegalArgumentException with a message for learners and lesson authors if the text is malformed
     */
    public static Value parse(String text) {
        String digits = text;
        if (text.startsWith("0b")) {
            digits = text.substring(2);
            if (digits.isEmpty() || digits.startsWith("_")) {
                throw new IllegalArgumentException(malformed(text));
            }
            digits = digits.replace("_", "");
        } else if (text.length() != 1) {
            throw new IllegalArgumentException(malformed(text));
        }
        digits = digits.replace('x', 'X').replace('z', 'Z');
        if (!digits.matches("[01XZ-]+")) {
            throw new IllegalArgumentException(malformed(text));
        }
        if (digits.length() > MAX_DIGITS) {
            throw new IllegalArgumentException("\"" + text + "\" has " + digits.length() + " digits; a value has at"
                    + " most " + MAX_DIGITS);
        }
        return new Value(digits);
    }

    private static String malformed(String text) {
        return "\"" + text + "\" is not a value: write one digit 0, 1, X, Z or - (don't care), or 0b followed by one"
                + " digit per bit, most significant first, such as \"0b01X-\"";
    }

    /** a known value of {@code width} bits */
    public static Value of(long value, int width) {
        StringBuilder sb = new StringBuilder(width);
        for (int i = width - 1; i >= 0; i--) {
            sb.append((value >>> i & 1) != 0 ? '1' : '0');
        }
        return new Value(sb.toString());
    }

    /** number of digits written */
    public int length() {
        return digits.length();
    }

    /** true if the value can be used for a port of {@code width} bits: one digit per bit, or a single digit */
    public boolean fits(int width) {
        return digits.length() == 1 || digits.length() == width;
    }

    /** this value with a single digit repeated to {@code width} digits (a value that already fits is unchanged) */
    public Value expand(int width) {
        return digits.length() == 1 && width > 1 ? new Value(digits.repeat(width)) : this;
    }

    /** digit {@code bit} (0 = least significant) of the value expanded to its port */
    public char digit(int bit) {
        return digits.length() == 1 ? digits.charAt(0) : digits.charAt(digits.length() - 1 - bit);
    }

    /** true if some digit is {@code -} */
    public boolean hasDontCare() {
        return digits.indexOf('-') >= 0;
    }

    /** true if every digit is 0 or 1 */
    public boolean isKnown() {
        return digits.matches("[01]+");
    }

    /** the canonical spelling: one digit as is, more as {@code 0b} and the digits */
    @Override
    public String toString() {
        return digits.length() == 1 ? digits : "0b" + digits;
    }
}
