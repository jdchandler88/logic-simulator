package com.darchan.netlist.json;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class JsonTest {

    @Test
    void parsesEveryKindOfValueAndKeepsMemberOrder() {
        JsonValue v = JsonParser.parse(" {\"z\": 1, \"a\": [true, false, null, -2.50e+3, \"x\\ty\"], \"m\": {}} ");
        JsonValue.Obj o = (JsonValue.Obj) v;
        assertEquals(List.of("z", "a", "m"), o.keys());
        JsonValue.Arr a = (JsonValue.Arr) o.get("a").orElseThrow();
        assertEquals(new JsonValue.Bool(true), a.items().get(0));
        assertEquals(new JsonValue.Bool(false), a.items().get(1));
        assertEquals(JsonValue.Null.INSTANCE, a.items().get(2));
        assertEquals(new JsonValue.Num("-2.50e+3"), a.items().get(3));
        assertEquals(new JsonValue.Str("x\ty"), a.items().get(4));
        assertEquals(JsonValue.Obj.EMPTY, o.get("m").orElseThrow());
        assertEquals(Optional.empty(), o.get("nope"));
    }

    @Test
    void writesCompactlyAndRoundTripsExactly() {
        String text = "{\"b\": [1, 2.0, -0, 1E5], \"a\": {\"x\": null, \"y\": true}, \"s\": \"\\\"q\\\" \\\\ é\\n\"}";
        JsonValue v = JsonParser.parse(text);
        assertEquals(text, JsonWriter.compact(v));
        assertEquals(v, JsonParser.parse(JsonWriter.compact(v)));
        assertEquals("[]", JsonWriter.compact(JsonParser.parse("[ ]")));
        assertEquals("{}", JsonWriter.compact(JsonParser.parse("{ }")));
    }

    @Test
    void escapesControlCharacters() {
        assertEquals("\"a\\u0001\\r\\t\"", JsonWriter.quote("a\u0001\r\t"));
        assertEquals(new JsonValue.Str("a\u0001\r\t/\b\f"), JsonParser.parse("\"a\\u0001\\r\\t\\/\\b\\f\""));
        assertEquals(new JsonValue.Str("\u00e9\u20ac"), JsonParser.parse("\"\\u00E9\\u20aC\""));
    }

    @Test
    void acceptsAByteOrderMark() {
        assertEquals(JsonValue.Num.of(7), JsonParser.parse("\uFEFF7"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "''|1|1|missing",
            "'{'|1|2|expected a key",
            "'{\"a\" 1}'|1|6|expected ':'",
            "'{\"a\": 1 \"b\": 2}'|1|9|expected ',' or '}'",
            "'[1 2]'|1|4|expected ',' or ']'",
            "'[1,'|1|4|missing",
            "'{\"a\": 1,'|1|9|expected a key",
            "'{\"a\": 1, \"a\": 2}'|1|10|duplicate key \"a\"",
            "'\"abc'|1|5|unterminated string",
            "'\"a\\qb\"'|1|4|unknown escape",
            "'\"\\u12\"'|1|4|truncated",
            "'\"\\u12zz\"'|1|4|bad \\u escape",
            "'01'|1|2|leading zeros",
            "'-'|1|2|needs digits",
            "'1.'|1|3|decimal point",
            "'1e'|1|3|exponent",
            "'tru'|1|1|unexpected character 't'",
            "'@'|1|1|unexpected character '@'",
            "'1 2'|1|3|after the end",
            "'{\"a\": 1'|1|8|expected ',' or '}'",
    })
    void reportsSyntaxErrorsWithLineAndColumn(String text, int line, int column, String message) {
        JsonSyntaxException e = assertThrows(JsonSyntaxException.class, () -> JsonParser.parse(text));
        assertTrue(e.detail().contains(message), e.getMessage());
        assertEquals(line, e.line(), e.getMessage());
        assertEquals(column, e.column(), e.getMessage());
        assertTrue(e.getMessage().startsWith("line " + line + ", column " + column + ": "));
    }

    @Test
    void countsLines() {
        JsonSyntaxException e = assertThrows(JsonSyntaxException.class, () -> JsonParser.parse("[1,\n  ]"));
        assertEquals(2, e.line());
        assertEquals(3, e.column());
    }

    @Test
    void rejectsRawControlCharactersInStrings() {
        JsonSyntaxException e = assertThrows(JsonSyntaxException.class, () -> JsonParser.parse("\"a\u0001\""));
        assertTrue(e.detail().contains("control character"), e.getMessage());
        assertTrue(assertThrows(JsonSyntaxException.class, () -> JsonParser.parse("\u0002")).detail()
                .contains("\\u0002"));
        assertTrue(assertThrows(JsonSyntaxException.class, () -> JsonParser.parse("[1\u0003]")).detail()
                .contains("\\u0003"));
    }

    @Test
    void limitsNesting() {
        String deep = "[".repeat(JsonParser.MAX_DEPTH + 1) + "]".repeat(JsonParser.MAX_DEPTH + 1);
        assertTrue(assertThrows(JsonSyntaxException.class, () -> JsonParser.parse(deep)).detail().contains("nested"));
        String ok = "{\"a\":".repeat(JsonParser.MAX_DEPTH - 1) + "[]" + "}".repeat(JsonParser.MAX_DEPTH - 1);
        assertInstanceOf(JsonValue.Obj.class, JsonParser.parse(ok));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "12", "1.5", "-0.25", "3e8", "1E-3", "2.5e+10"})
    void keepsNumberTextExactly(String text) {
        assertEquals(text, JsonWriter.compact(JsonParser.parse(text)));
    }

    @Test
    void numbersConvertToLongOnlyWhenWhole() {
        assertEquals(Optional.of(42L), new JsonValue.Num("42").asLong());
        assertEquals(Optional.of(-7L), new JsonValue.Num("-7").asLong());
        assertEquals(Optional.of(4L), new JsonValue.Num("4.0").asLong());
        assertEquals(Optional.of(4L), new JsonValue.Num("4e0").asLong());
        assertEquals(Optional.of(1000L), new JsonValue.Num("1E3").asLong());
        assertEquals(Optional.of(0L), new JsonValue.Num("0.0e5").asLong());
        assertEquals(Optional.of(0L), new JsonValue.Num("-0").asLong());
        assertEquals(Optional.empty(), new JsonValue.Num("4.5").asLong());
        assertEquals(Optional.empty(), new JsonValue.Num("1e-3").asLong());
        assertEquals(Optional.empty(), new JsonValue.Num("99999999999999999999").asLong());
        assertEquals(Optional.empty(), new JsonValue.Num("1e99999999999").asLong());
        assertEquals(Optional.of(Long.MAX_VALUE), new JsonValue.Num("9223372036854775807").asLong());
        assertThrows(IllegalArgumentException.class, () -> new JsonValue.Num("1."));
        assertThrows(IllegalArgumentException.class, () -> new JsonValue.Num("+1"));
    }

    @Test
    void objectsRejectDuplicateKeysAndSupportWith() {
        assertThrows(IllegalArgumentException.class, () -> new JsonValue.Obj(List.of(
                new JsonValue.Member("a", JsonValue.Null.INSTANCE), new JsonValue.Member("a", JsonValue.Null.INSTANCE))));
        JsonValue.Obj o = JsonValue.Obj.EMPTY.with("a", JsonValue.Num.of(1)).with("b", JsonValue.Num.of(2))
                .with("a", JsonValue.Num.of(3));
        assertEquals("{\"a\": 3, \"b\": 2}", JsonWriter.compact(o));
        assertFalse(o.isEmpty());
        assertTrue(JsonValue.Obj.EMPTY.isEmpty());
    }

    @Test
    void typeNames() {
        assertEquals("object", JsonValue.Obj.EMPTY.typeName());
        assertEquals("array", new JsonValue.Arr(List.of()).typeName());
        assertEquals("string", new JsonValue.Str("").typeName());
        assertEquals("number", JsonValue.Num.of(1).typeName());
        assertEquals("boolean", new JsonValue.Bool(true).typeName());
        assertEquals("null", JsonValue.Null.INSTANCE.typeName());
    }
}
