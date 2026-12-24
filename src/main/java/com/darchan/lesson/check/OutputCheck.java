package com.darchan.lesson.check;

import com.darchan.lesson.Value;

import java.util.Objects;

/**
 * One output at one step: what was expected and what the circuit produced.
 *
 * @param port     the output port
 * @param expected the expected value, one digit per bit; {@code -} digits are not compared
 * @param actual   the circuit's value, one digit {@code 0 1 X Z} per bit
 * @param status   the verdict
 */
public record OutputCheck(String port, Value expected, Value actual, Status status) {

    /** the verdict on one output */
    public enum Status {
        /** every compared bit matches */
        OK,
        /** a bit differs, and no bit is X or Z where 0 or 1 was expected */
        WRONG,
        /** some bit is X or Z where 0 or 1 was expected */
        UNKNOWN;

        public String json() {
            return name().toLowerCase();
        }
    }

    public OutputCheck {
        Objects.requireNonNull(port, "port");
        Objects.requireNonNull(expected, "expected");
        Objects.requireNonNull(actual, "actual");
        Objects.requireNonNull(status, "status");
    }

    /**
     * Compares bit by bit: {@code -} matches anything; an expected {@code X} or {@code Z} must be matched exactly;
     * an {@code X} or {@code Z} where 0 or 1 was expected is {@link Status#UNKNOWN}, any other difference
     * {@link Status#WRONG}.
     *
     * @param expected expanded to the width of {@code actual} if it is a single digit
     */
    public static OutputCheck of(String port, Value expected, Value actual) {
        Value e = expected.expand(actual.length());
        Status status = Status.OK;
        for (int i = 0; i < actual.length(); i++) {
            char want = e.digit(i);
            char got = actual.digit(i);
            if (want == '-' || want == got) {
                continue;
            }
            if ((want == '0' || want == '1') && (got == 'X' || got == 'Z')) {
                status = Status.UNKNOWN;
            } else if (status == Status.OK) {
                status = Status.WRONG;
            }
        }
        return new OutputCheck(port, e, actual, status);
    }

    public boolean ok() {
        return status == Status.OK;
    }
}
