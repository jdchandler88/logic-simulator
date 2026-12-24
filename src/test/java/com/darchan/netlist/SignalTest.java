package com.darchan.netlist;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SignalTest {

    private static final Map<String, Integer> WIDTHS = Map.of("a", 4, "b", 8, "c", 1);

    private static List<String> bits(String text) {
        return Signal.parse(text).bits(WIDTHS::get).stream().map(Object::toString).toList();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "a|a",
            "  a  |a",
            "b[3]|b[3]",
            "b[ 7 : 4 ]|b[7:4]",
            "b[2:2]|b[2]",
            "0|0",
            "1|1",
            "0b1|1",
            "0b0101|0b0101",
            "0b01_01|0b0101",
            "0b1_|1",
            "{a}|a",
            "{a,b[1]}|{a, b[1]}",
            "{ c , 0b10 , b[7:6] }|{c, 0b10, b[7:6]}",
            "_x9|_x9",
    })
    void parsesAndPrintsCanonically(String text, String canonical) {
        Signal s = Signal.parse(text);
        assertEquals(canonical, s.toString());
        assertEquals(s, Signal.parse(canonical));
    }

    @Test
    void bitsAreLeastSignificantFirst() {
        assertEquals(List.of("a[0]", "a[1]", "a[2]", "a[3]"), bits("a"));
        assertEquals(List.of("b[4]", "b[5]", "b[6]", "b[7]"), bits("b[7:4]"));
        assertEquals(List.of("b[5]"), bits("b[5]"));
        assertEquals(List.of("0", "1", "1"), bits("0b110"));
        // {msb, ..., lsb}: c is the most significant bit, the literal the least significant
        assertEquals(List.of("1", "0", "a[0]", "a[1]", "a[2]", "a[3]", "c[0]"), bits("{c, a, 0b01}"));
    }

    @Test
    void literalAccessors() {
        Signal.Literal l = new Signal.Literal("0110");
        assertEquals(4, l.width());
        assertFalse(l.bit(0));
        assertTrue(l.bit(1));
        assertTrue(l.bit(2));
        assertFalse(l.bit(3));
    }

    @Test
    void refsListsNamedSignals() {
        assertEquals(List.of(Signal.Ref.whole("a"), Signal.Ref.bit("b", 2)), Signal.parse("{a, 0, b[2]}").refs());
        assertEquals(List.of(Signal.Ref.whole("a")), Signal.parse("a").refs());
        assertEquals(List.of(), Signal.parse("0b11").refs());
        assertTrue(Signal.Ref.whole("a").isWhole());
        assertFalse(Signal.Ref.bit("a", 0).isWhole());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "''|1|empty",
            "'   '|4|empty",
            "a[|3|bit number",
            "a[x]|3|bit number",
            "a[3|4|expected ']'",
            "a[3:]|5|bit number",
            "a[3:1|6|expected ']'",
            "a[1:3]|7|most significant bit first: a[3:1]",
            "a[99999999]|3|too large",
            "a[00000000]|3|too large",
            "{a, b|6|missing '}'",
            "{a; b}|3|expected ',' or '}'",
            "{a, {b}}|5|cannot be nested",
            "{}|2|found '}'",
            "{a,}|4|found '}'",
            "a b|3|unexpected 'b'",
            "a]|2|unexpected ']'",
            "2|1|names cannot start with a digit",
            "1a|1|names cannot start with a digit",
            "0b|1|needs digits after 0b",
            "0b_1|1|needs digits after 0b",
            "0b12|4|only the digits 0 and 1",
            "0x1F|1|names cannot start with a digit",
            "-a|1|found '-'",
            "{|2|expected a net name",
    })
    void reportsSyntaxErrorsWithAColumn(String text, int column, String message) {
        Signal.SignalSyntaxException e = assertThrows(Signal.SignalSyntaxException.class, () -> Signal.parse(text));
        assertTrue(e.getMessage().contains(message), e.getMessage());
        assertEquals(column, e.column(), e.getMessage());
        assertEquals(text, e.text());
    }

    @Test
    void recordsCheckTheirInvariants() {
        assertThrows(IllegalArgumentException.class, () -> new Signal.Ref("a", 1, null));
        assertThrows(IllegalArgumentException.class, () -> new Signal.Ref("a", null, 1));
        assertThrows(IllegalArgumentException.class, () -> new Signal.Ref("a", 1, 2));
        assertThrows(IllegalArgumentException.class, () -> new Signal.Ref("a", 1, -1));
        assertThrows(IllegalArgumentException.class, () -> new Signal.Literal(""));
        assertThrows(IllegalArgumentException.class, () -> new Signal.Literal("012"));
        assertThrows(IllegalArgumentException.class, () -> new Signal.Concat(List.of(Signal.Ref.whole("a"))));
        Signal inner = new Signal.Concat(List.of(Signal.Ref.whole("a"), Signal.Ref.whole("b")));
        assertThrows(IllegalArgumentException.class, () -> new Signal.Concat(List.of(inner, Signal.Ref.whole("c"))));
    }

    @Test
    void bitToString() {
        assertEquals("x[3]", new Signal.NetBit("x", 3).toString());
        assertEquals("1", new Signal.ConstBit(true).toString());
        assertEquals("0", new Signal.ConstBit(false).toString());
    }
}
