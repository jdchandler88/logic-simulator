package com.darchan.netlist;

import com.darchan.netlist.json.JsonParser;
import com.darchan.netlist.json.JsonValue;
import com.darchan.netlist.json.JsonWriter;
import com.darchan.netlist.validate.NetlistValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The JSON Schema in docs/schema, the Java reader and the examples in docs/NETLIST_FORMAT.md agree: whatever the
 * schema accepts the reader accepts and vice versa (the one documented exception: a slice written least significant
 * bit first, which a regular expression cannot catch), and every example in the spec and every library file is
 * valid.
 */
class SchemaConformanceTest {

    private static final Path SCHEMA = Path.of("docs/schema/netlist.schema.json");
    private static final Path SPEC = Path.of("docs/NETLIST_FORMAT.md");
    private static final Path LIBRARY = Path.of("src/main/resources/netlist/lib");

    private static MiniJsonSchema schema() throws IOException {
        return new MiniJsonSchema(JsonParser.parse(Files.readString(SCHEMA)));
    }

    private static boolean readerAccepts(String text) {
        try {
            NetlistReader.read(text);
            return true;
        } catch (NetlistFormatException e) {
            return false;
        }
    }

    @Test
    void theSchemaIsValidJsonAndUsesOnlyCheckedKeywords() throws IOException {
        assertEquals(List.of(), schema().validate(JsonParser.parse(NetlistReaderWriterTest.FULL_ADDER)));
    }

    @Test
    void everyJsonExampleInTheSpecIsAValidDocument() throws IOException {
        String spec = Files.readString(SPEC);
        Matcher m = Pattern.compile("```json\\n(.*?)```", Pattern.DOTALL).matcher(spec);
        int examples = 0;
        MiniJsonSchema schema = schema();
        while (m.find()) {
            String example = m.group(1);
            assertEquals(List.of(), schema.validate(JsonParser.parse(example)), example);
            Netlist n = NetlistReader.read(example);
            assertEquals(n, NetlistReader.read(NetlistWriter.write(n)));
            examples++;
        }
        assertTrue(examples >= 3, "examples found: " + examples);
    }

    @Test
    void everyLibraryFileIsValidAndCanonical() throws IOException {
        MiniJsonSchema schema = schema();
        List<Path> files;
        try (Stream<Path> s = Files.list(LIBRARY)) {
            files = s.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
        assertFalse(files.isEmpty());
        for (Path f : files) {
            String text = Files.readString(f);
            assertEquals(List.of(), schema.validate(JsonParser.parse(text)), f.toString());
            Netlist n = NetlistReader.read(text);
            assertEquals(text, NetlistWriter.write(n), f + " is not in canonical layout");
            assertFalse(NetlistValidator.validate(n).hasErrors(), () -> f + ":\n" + NetlistValidator.validate(n));
        }
    }

    @Test
    void theValidationExampleInTheSpecShowsWhatTheValidatorSays() throws IOException {
        String spec = Files.readString(SPEC);
        Matcher m = Pattern.compile("Example: for\\n\\n```text\\n(.*?)```.*?prints\\n\\n```text\\n(.*?)```",
                Pattern.DOTALL).matcher(spec);
        assertTrue(m.find(), "validation example not found in the spec");
        Netlist n = NetlistReader.read(HEAD + m.group(1) + "]}");
        assertEquals(m.group(2), NetlistValidator.validate(n) + "\n");
    }

    @Test
    void theAluFileUsesTheSameAddersAsTheArithmeticLibrary() throws IOException {
        Netlist alu = NetlistReader.read(LIBRARY.resolve("alu8080.json"));
        Netlist arith = NetlistReader.read(LIBRARY.resolve("arith.json"));
        assertEquals(alu.modules().size(), alu.withLibrary(arith).modules().size()); // identical duplicates merge
    }

    private static final String HEAD = "{\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": [";

    private static String module(String body) {
        return HEAD + "{\"name\": \"m\"" + body + "}]}";
    }

    private static String pin(String signal) {
        return module(", \"instances\": [{\"name\": \"u\", \"type\": \"BUF\", \"pins\": {\"in\": "
                + JsonWriter.quote(signal) + "}}]");
    }

    /** documents both must accept */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": []}",
            "{\"format\": \"darchan-netlist\", \"version\": 1.0, \"modules\": [], \"top\": \"_t\", \"meta\": {\"a\": [1]}}",
            HEAD + "{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"inout\", \"width\": 64}]}]}",
            HEAD + "{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\", \"width\": 8.0}]}]}",
            HEAD + "{\"name\": \"m\", \"nets\": [{\"name\": \"n\", \"width\": 1, \"meta\": {}}]}]}",
            HEAD + "{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"anything\", \"params\": {\"w\": 1.5, \"s\": \"x\"}}]}]}",
    })
    void bothAccept(String doc) throws IOException {
        assertEquals(List.of(), schema().validate(JsonParser.parse(doc)), doc);
        assertTrue(readerAccepts(doc), doc);
    }

    /** documents both must reject */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"format\": \"netlist\", \"version\": 1, \"modules\": []}",
            "{\"format\": \"darchan-netlist\", \"version\": 2, \"modules\": []}",
            "{\"format\": \"darchan-netlist\", \"modules\": []}",
            "{\"format\": \"darchan-netlist\", \"version\": 1}",
            "{\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": [], \"extra\": 1}",
            "{\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": [], \"top\": \"a-b\"}",
            "{\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": [], \"meta\": [1]}",
            HEAD + "{}]}",
            HEAD + "{\"name\": \"9m\"}]}",
            HEAD + "{\"name\": \"m\", \"wires\": []}]}",
            HEAD + "{\"name\": \"m\", \"ports\": [{\"name\": \"a\"}]}]}",
            HEAD + "{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"output\"}]}]}",
            HEAD + "{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\", \"width\": 0}]}]}",
            HEAD + "{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\", \"width\": 65}]}]}",
            HEAD + "{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\", \"width\": 2.5}]}]}",
            HEAD + "{\"name\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\", \"x\": 1}]}]}",
            HEAD + "{\"name\": \"m\", \"nets\": [{\"name\": \"n\", \"width\": \"2\"}]}]}",
            HEAD + "{\"name\": \"m\", \"instances\": [{\"name\": \"u\"}]}]}",
            HEAD + "{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"AND\", \"params\": {\"w\": true}}]}]}",
            HEAD + "{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"AND\", \"params\": {\"9\": 1}}]}]}",
            HEAD + "{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"AND\", \"pins\": {\"a b\": \"x\"}}]}]}",
            HEAD + "{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"AND\", \"pins\": {\"a\": 1}}]}]}",
            HEAD + "{\"name\": \"m\", \"instances\": [{\"name\": \"u\", \"type\": \"AND\", \"meta\": \"x\"}]}]}",
    })
    void bothReject(String doc) throws IOException {
        assertNotEquals(List.of(), schema().validate(JsonParser.parse(doc)), doc);
        assertFalse(readerAccepts(doc), doc);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", " a ", "a[3]", "a [ 3 : 0 ]", "0", "1", "0b0", "0b01_10_", "{a}", "{ a , b[1] , 0b11 }",
            "_x", "x9[1234567]"})
    void signalsBothAccept(String signal) throws IOException {
        assertEquals(List.of(), schema().validate(JsonParser.parse(pin(signal))), signal);
        assertTrue(readerAccepts(pin(signal)), signal);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "9a", "a[", "a[]", "a[1:]", "a[x]", "a[12345678]", "{}", "{a,}", "{a, {b}}", "a b",
            "0b", "0b2", "0b_1", "2", "0x1", "a\tb", "{a", "a}", "-1", "a[-1]"})
    void signalsBothReject(String signal) throws IOException {
        assertNotEquals(List.of(), schema().validate(JsonParser.parse(pin(signal))), signal);
        assertFalse(readerAccepts(pin(signal)), signal);
    }

    @Test
    void onlyTheReaderCatchesAReversedSlice() throws IOException {
        assertEquals(List.of(), schema().validate(JsonParser.parse(pin("a[0:3]"))));
        assertFalse(readerAccepts(pin("a[0:3]")));
    }

    @Test
    void theCheckerItselfRejectsWhatItCannotCheck() {
        MiniJsonSchema bad = new MiniJsonSchema(JsonParser.parse("{\"allOf\": []}"));
        assertThrows(IllegalStateException.class, () -> bad.validate(JsonValue.Null.INSTANCE));
        MiniJsonSchema remote = new MiniJsonSchema(JsonParser.parse("{\"$ref\": \"other.json\"}"));
        assertThrows(IllegalStateException.class, () -> remote.validate(JsonValue.Null.INSTANCE));
        MiniJsonSchema pointer = new MiniJsonSchema(JsonParser.parse("{\"$ref\": \"#/properties/a\"}"));
        assertThrows(IllegalStateException.class, () -> pointer.validate(JsonValue.Null.INSTANCE));
        List<String> errors = new ArrayList<>(new MiniJsonSchema(JsonParser.parse(
                "{\"type\": \"integer\", \"minimum\": 2, \"maximum\": 3}")).validate(JsonParser.parse("4")));
        assertEquals(1, errors.size(), errors::toString);
    }
}
