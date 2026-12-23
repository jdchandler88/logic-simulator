package com.darchan.netlist;

import com.darchan.netlist.json.JsonValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class PrimitiveTest {

    private static String pins(Primitive.Shape s) {
        StringBuilder sb = new StringBuilder();
        for (Primitive.PinSpec p : s.pins()) {
            sb.append(p.name()).append(':').append(p.direction()).append(p.width()).append(p.optional() ? "?" : "")
                    .append(' ');
        }
        return sb.toString().trim();
    }

    @Test
    void defaultShapes() {
        assertEquals("in:in1 out:out1", pins(Primitive.NOT.shape(List.of())));
        assertEquals("in:in1 out:out1", pins(Primitive.BUF.shape(List.of())));
        assertEquals("in0:in1 in1:in1 out:out1", pins(Primitive.AND.shape(List.of())));
        assertEquals("in:in1 en:in1 out:out1", pins(Primitive.TRISTATE.shape(List.of())));
        assertEquals("d:in1 clk:in1 en:in1? q:out1", pins(Primitive.DFF.shape(List.of())));
        assertEquals("out:out1", pins(Primitive.CONST.shape(List.of(Param.of("value", "1")))));
        assertEquals("0", Primitive.DFF.shape(List.of()).init());
        assertEquals("", Primitive.AND.shape(List.of()).init());
        assertEquals(1, Primitive.NOT.shape(List.of()).inputs());
    }

    @Test
    void parameterisedShapes() {
        Primitive.Shape xor = Primitive.XOR.shape(List.of(Param.of("inputs", 3), Param.of("width", 8)));
        assertEquals("in0:in8 in1:in8 in2:in8 out:out8", pins(xor));
        assertEquals(3, xor.inputs());
        assertEquals(8, xor.width());
        Primitive.Shape dff = Primitive.DFF.shape(List.of(Param.of("width", 4), Param.of("init", "0b1010")));
        assertEquals("d:in4 clk:in1 en:in1? q:out4", pins(dff));
        assertEquals("1010", dff.init());
        assertEquals("1111", Primitive.DFF.shape(List.of(Param.of("width", 4), Param.of("init", "1"))).init());
        assertEquals("000", Primitive.DFF.shape(List.of(Param.of("width", 3), Param.of("init", "0b0"))).init());
        Primitive.Shape k = Primitive.CONST.shape(List.of(Param.of("value", "0b0110")));
        assertEquals(4, k.width());
        assertEquals("0110", k.value());
        assertTrue(Primitive.Shape.digit("0110", 1));
        assertFalse(Primitive.Shape.digit("0110", 0));
        assertEquals(Optional.of(new Primitive.PinSpec("en", Direction.IN, 1, true)), dff.pin("en"));
        assertEquals(Optional.empty(), dff.pin("rst"));
        assertTrue(dff.problems().isEmpty());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "AND|widht|8|widht|Did you mean \"width\"",
            "AND|colour|8|colour|its parameters are width, inputs.",
            "AND|width|0|width|from 1 to 64, not 0",
            "AND|width|65|width|not 65",
            "AND|inputs|1|inputs|from 2 to 64, not 1",
            "AND|inputs|65|inputs|not 65",
            "NOT|inputs|2|inputs|a NOT gate has no parameter \"inputs\"",
            "DFF|init|0b101|init|has 3 bits but the flip-flop is 1 bits wide",
            "DFF|init|2|init|binary digits",
            "CONST|value|x|value|binary digits",
    })
    void reportsBadParameters(String type, String param, String value, String problemParam, String message) {
        JsonValue v = value.matches("-?[0-9]+") && !type.equals("DFF") && !type.equals("CONST")
                ? JsonValue.Num.of(Long.parseLong(value)) : new JsonValue.Str(value);
        Primitive.Shape s = Primitive.byName(type).orElseThrow().shape(List.of(new Param(param, v)));
        assertEquals(1, s.problems().size(), s.problems()::toString);
        assertEquals(problemParam, s.problems().get(0).param());
        assertTrue(s.problems().get(0).message().contains(message), s.problems().get(0).message());
    }

    @Test
    void moreParameterProblems() {
        Primitive.Shape s = Primitive.AND.shape(List.of(Param.of("width", "8")));
        assertTrue(s.problems().get(0).message().contains("not \"8\""), s.problems()::toString);
        assertEquals(1, s.width());
        s = Primitive.AND.shape(List.of(new Param("width", new JsonValue.Num("2.5"))));
        assertTrue(s.problems().get(0).message().contains("not 2.5"), s.problems()::toString);
        s = Primitive.DFF.shape(List.of(Param.of("init", 1)));
        assertTrue(s.problems().get(0).message().contains("not 1."), s.problems()::toString);
        s = Primitive.CONST.shape(List.of());
        assertTrue(s.problems().get(0).message().contains("needs a \"value\""), s.problems()::toString);
        assertEquals(1, s.width());
        s = Primitive.CONST.shape(List.of(Param.of("value", "0b" + "1".repeat(65))));
        assertTrue(s.problems().get(0).message().contains("at most 64 bits"), s.problems()::toString);
        s = Primitive.CONST.shape(List.of(Param.of("value", "{a, b}")));
        assertTrue(s.problems().get(0).message().contains("binary digits"), s.problems()::toString);
        s = Primitive.AND.shape(List.of(Param.of("width", 2), Param.of("width", 2)));
        assertTrue(s.problems().get(0).message().contains("given twice"), s.problems()::toString);
    }

    @Test
    void classification() {
        assertTrue(Primitive.XNOR.isMultiInputGate());
        assertFalse(Primitive.NOT.isMultiInputGate());
        assertFalse(Primitive.TRISTATE.isMultiInputGate());
        assertTrue(Primitive.TRISTATE.isCombinational());
        assertFalse(Primitive.DFF.isCombinational());
        assertFalse(Primitive.CONST.isCombinational());
        assertEquals(Optional.of(Primitive.DFF), Primitive.byName("DFF"));
        assertEquals(Optional.empty(), Primitive.byName("dff"));
        assertEquals("D flip-flop", Primitive.DFF.description());
        assertEquals("a D flip-flop", Primitive.DFF.withArticle());
        assertEquals("an XOR gate", Primitive.XOR.withArticle());
        assertEquals("an AND gate", Primitive.AND.withArticle());
        assertEquals(11, Primitive.names().size());
    }

    @ParameterizedTest
    @EnumSource(Primitive.class)
    void everyPrimitiveHasAnOutputAndKnowsItsParameters(Primitive p) {
        List<Param> params = p == Primitive.CONST ? List.of(Param.of("value", "1")) : List.of();
        Primitive.Shape s = p.shape(params);
        assertEquals(Direction.OUT, s.pins().get(s.pins().size() - 1).direction());
        assertFalse(p.parameterNames().isEmpty());
        assertTrue(s.problems().isEmpty());
    }

    @Test
    void names() {
        assertTrue(Names.isIdentifier("_a9"));
        assertFalse(Names.isIdentifier("9a"));
        assertFalse(Names.isIdentifier(""));
        assertFalse(Names.isIdentifier(null));
        assertFalse(Names.isIdentifier("a.b"));
        assertTrue(Names.isReserved("X"));
        assertTrue(Names.isReserved("Z"));
        assertFalse(Names.isReserved("x"));
        assertEquals(Optional.of("full_adder"), Names.closest("full_addr", List.of("half_adder", "full_adder")));
        assertEquals(Optional.of("AND"), Names.closest("and", List.of("NOT", "AND", "NAND")));
        assertEquals(Optional.empty(), Names.closest("zzzzzz", List.of("AND")));
        assertEquals(Optional.empty(), Names.closest("a", List.of()));
        assertEquals(3, Names.distance("kitten", "sitting"));
        assertEquals(0, Names.distance("", ""));
        assertEquals(1, Names.distance("widht", "width")); // a swap of neighbours is one typo
        assertEquals(3, Names.distance("", "abc"));
    }
}
