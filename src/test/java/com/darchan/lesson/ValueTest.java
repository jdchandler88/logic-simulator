package com.darchan.lesson;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class ValueTest {

    @ParameterizedTest
    @CsvSource({"0, 0, 0", "1, 1, 1", "x, X, X", "Z, Z, Z", "-, -, -", "0b1, 1, 1", "0b01xz-, 01XZ-, 0b01XZ-",
            "0b1_0_1, 101, 0b101"})
    void parsesAndWritesCanonically(String text, String digits, String canonical) {
        Value v = Value.parse(text);
        assertEquals(digits, v.digits());
        assertEquals(canonical, v.toString());
        assertEquals(v, Value.parse(v.toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "2", "01", "0b", "0b_1", "0b2", "b01", "0x1", "X1", "  1"})
    void rejectsMalformedText(String text) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Value.parse(text));
        assertTrue(e.getMessage().contains("is not a value"), e.getMessage());
    }

    @Test
    void atMost64Digits() {
        assertEquals(64, Value.parse("0b" + "1".repeat(64)).length());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> Value.parse("0b" + "1".repeat(65)));
        assertEquals("\"0b" + "1".repeat(65) + "\" has 65 digits; a value has at most 64", e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> new Value("1".repeat(65)));
        assertThrows(IllegalArgumentException.class, () -> new Value(""));
        assertThrows(IllegalArgumentException.class, () -> new Value("x"));
    }

    @Test
    void widthsDigitsAndKnownness() {
        Value one = Value.parse("1");
        assertTrue(one.fits(1) && one.fits(8));
        assertEquals("1111", one.expand(4).digits());
        assertEquals(one, one.expand(1));
        assertEquals('1', one.digit(5));
        Value v = Value.parse("0b10X-");
        assertTrue(v.fits(4));
        assertFalse(v.fits(3));
        assertEquals(v, v.expand(4));
        assertEquals('-', v.digit(0));
        assertEquals('X', v.digit(1));
        assertEquals('1', v.digit(3));
        assertTrue(v.hasDontCare());
        assertFalse(v.isKnown());
        assertTrue(Value.parse("0b10").isKnown());
        assertFalse(Value.parse("0b10").hasDontCare());
        assertEquals("0b00000101", Value.of(5, 8).toString());
        assertEquals("1", Value.of(-1, 1).toString());
        assertEquals(64, Value.of(-1, 64).length());
    }
}
