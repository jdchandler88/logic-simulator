package com.darchan.lesson;

import com.darchan.lesson.check.CheckReport;
import com.darchan.lesson.check.CheckResult;
import com.darchan.lesson.check.CheckResultWriter;
import com.darchan.lesson.check.LessonChecker;
import com.darchan.netlist.MiniJsonSchema;
import com.darchan.netlist.json.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * docs/LESSON_FORMAT.md, docs/schema/lesson.schema.json and the Java reader agree: the examples in the spec are what
 * the code reads and prints, the schema accepts every built-in lesson, and schema and reader accept and reject the
 * same documents (apart from the documented exception: a value with more than 64 digits).
 */
class LessonSpecTest {

    static final Path SPEC = Path.of("docs/LESSON_FORMAT.md");

    static MiniJsonSchema schema() throws IOException {
        return new MiniJsonSchema(JsonParser.parse(Files.readString(Path.of("docs/schema/lesson.schema.json"))),
                Map.of("netlist.schema.json", JsonParser.parse(Files.readString(Path.of(
                        "docs/schema/netlist.schema.json")))));
    }

    static String block(String fence, int index) throws IOException {
        Matcher m = Pattern.compile("```" + Pattern.quote(fence) + "\\n(.*?)```", Pattern.DOTALL)
                .matcher(Files.readString(SPEC));
        for (int i = 0; i <= index; i++) {
            assertTrue(m.find(), "block " + fence + " #" + index);
        }
        return m.group(1);
    }

    @Test
    void theFirstExampleIsTheFirstBuiltInLesson() throws IOException {
        String example = block("json", 0);
        assertEquals(Files.readString(Path.of("src/main/resources/lessons/ch1-not.json")), example);
        assertEquals(List.of(), schema().validate(JsonParser.parse(example)));
    }

    @Test
    void theResultExamplesAreWhatTheCheckerProduces() throws IOException {
        Lesson lesson = Catalog.resources().lesson("ch1-not").orElseThrow();
        CheckResult r = LessonChecker.check(lesson, Files.readString(Path.of(
                "src/test/resources/lessons/ch1-not/wrong-unconnected.json")), Catalog.resources());
        assertEquals(block("json result", 0), CheckResultWriter.write(r));
        String text = block("text", 3);
        assertEquals(text, CheckReport.format(r));
    }

    @Test
    void theKindTableListsEveryKindWithItsBuiltInHint() throws IOException {
        String spec = Files.readString(SPEC);
        for (FeedbackKind k : FeedbackKind.values()) {
            assertTrue(spec.contains("| `" + k.json() + "` | "), k.json());
            assertTrue(spec.contains(" | " + k.fallbackHint() + " |"), k.json());
        }
    }

    @Test
    void theSplitMixNumbersInTheSpecAreRight() throws IOException {
        var rng = new com.darchan.lesson.check.Stimuli.SplitMix64(0);
        String spec = Files.readString(SPEC);
        for (int i = 0; i < 3; i++) {
            assertTrue(spec.contains(String.format("`0x%016X`", rng.next())));
        }
    }

    @ParameterizedTest
    @MethodSource("com.darchan.lesson.SampleLessonsTest#lessonFiles")
    void everyBuiltInLessonMatchesTheSchema(Path file) throws IOException {
        assertEquals(List.of(), schema().validate(JsonParser.parse(Files.readString(file))));
    }

    private static boolean readerAccepts(String text) {
        try {
            LessonReader.read(text);
            return true;
        } catch (LessonFormatException e) {
            return false;
        }
    }

    static final String HEAD = "{\"format\": \"darchan-lesson\", \"version\": 1, \"id\": \"t\", \"title\": \"T\","
            + " \"chapter\": 1, \"goal\": \"g\", \"interface\": {\"module\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\":"
            + " \"in\"}, {\"name\": \"y\", \"dir\": \"out\"}]}";
    static final String ROWS = ", \"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\", \"1\"]]}";

    @ParameterizedTest
    @ValueSource(strings = {
            HEAD + ROWS + "}",
            HEAD + ROWS + ", \"meta\": {\"anything\": [1, 2]}, \"hints\": [], \"unlocks\": []}",
            HEAD + ", \"check\": {\"kind\": \"truth_table\", \"inputs\": [\"a\"], \"outputs\": [\"y\"], \"rows\": \"exhaustive\","
                    + " \"reference\": {\"library\": \"arith\", \"module\": \"half_adder\"}}}",
            HEAD + ", \"check\": {\"kind\": \"vectors\", \"steps\": [{}, {\"set\": {\"a\": \"0b1_0\"}, \"tick\": false,"
                    + " \"expect\": {\"y\": \"x\"}}]}}",
            HEAD + ", \"check\": {\"kind\": \"reference\", \"stimulus\": {\"seed\": -5, \"steps\": 1000000},"
                    + " \"reference\": {\"netlist\": {\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": []}}}}",
            HEAD + ", \"check\": {\"kind\": \"reference\", \"stimulus\": \"exhaustive\", \"reference\": {\"library\": \"a\"}}}",
            HEAD + ROWS + ", \"parts\": {}, \"library\": {}}",
            HEAD + ROWS + ", \"parts\": {\"allow\": [{\"type\": \"NAND\", \"max\": 0}], \"max_total\": 1}}",
            HEAD + ROWS + ", \"library\": {\"lessons\": [\"x-1\"], \"modules\": [{\"name\": \"q\"}]}}",
            HEAD + ROWS + ", \"starter\": {\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": []}}",
            HEAD + ROWS + ", \"hints\": [{\"code\": \"NL999\", \"text\": \"t\"}, {\"port\": \"y\", \"text\": \"{nope}\"},"
                    + " {\"kind\": \"oscillation\", \"code\": \"NL001\", \"port\": \"a\", \"text\": \"x\"}]}",
    })
    void bothAccept(String doc) throws IOException {
        assertEquals(List.of(), schema().validate(JsonParser.parse(doc)), doc);
        assertTrue(readerAccepts(doc), doc);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"format\": \"darchan-netlist\", \"version\": 1}",
            HEAD + "}",
            HEAD + ROWS + ", \"extra\": 1}",
            HEAD + ", \"check\": {\"kind\": \"truth_table\", \"rows\": []}}",
            HEAD + ", \"check\": {\"kind\": \"truth_table\", \"rows\": [[]]}}",
            HEAD + ", \"check\": {\"kind\": \"truth_table\", \"rows\": \"all\"}}",
            HEAD + ", \"check\": {\"kind\": \"truth_table\", \"rows\": [[\"2\"]]}}",
            HEAD + ", \"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0b\"]]}}",
            HEAD + ", \"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0b_1\"]]}}",
            HEAD + ", \"check\": {\"kind\": \"truth_table\", \"rows\": [[\"10\"]]}}",
            HEAD + ", \"check\": {\"kind\": \"truth_table\", \"rows\": [[1]]}}",
            HEAD + ", \"check\": {\"kind\": \"truth_table\", \"rows\": [[\"1\"]], \"steps\": []}}",
            HEAD + ", \"check\": {\"kind\": \"vectors\", \"steps\": []}}",
            HEAD + ", \"check\": {\"kind\": \"vectors\", \"steps\": [{\"tick\": 1}]}}",
            HEAD + ", \"check\": {\"kind\": \"vectors\", \"steps\": [{\"set\": {\"a\": \"q\"}}]}}",
            HEAD + ", \"check\": {\"kind\": \"vectors\", \"steps\": [{\"set\": {\"9a\": \"1\"}}]}}",
            HEAD + ", \"check\": {\"kind\": \"vectors\", \"steps\": [{\"wait\": true}]}}",
            HEAD + ", \"check\": {\"kind\": \"reference\", \"stimulus\": \"exhaustive\"}}",
            HEAD + ", \"check\": {\"kind\": \"reference\", \"stimulus\": \"random\", \"reference\": {\"library\": \"a\"}}}",
            HEAD + ", \"check\": {\"kind\": \"reference\", \"stimulus\": {\"seed\": 1}, \"reference\": {\"library\": \"a\"}}}",
            HEAD + ", \"check\": {\"kind\": \"reference\", \"stimulus\": {\"seed\": 1, \"steps\": 0}, \"reference\": {\"library\": \"a\"}}}",
            HEAD + ", \"check\": {\"kind\": \"reference\", \"stimulus\": {\"seed\": 1.5, \"steps\": 1}, \"reference\": {\"library\": \"a\"}}}",
            HEAD + ", \"check\": {\"kind\": \"reference\", \"stimulus\": \"exhaustive\", \"reference\": {}}}",
            HEAD + ", \"check\": {\"kind\": \"reference\", \"stimulus\": \"exhaustive\", \"reference\": {\"library\": \"a\","
                    + " \"netlist\": {\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": []}}}}",
            HEAD + ", \"check\": {\"kind\": \"reference\", \"stimulus\": \"exhaustive\", \"reference\": {\"library\": \"A\"}}}",
            HEAD + ", \"check\": {\"kind\": \"reference\", \"stimulus\": \"exhaustive\", \"reference\": {\"netlist\": {}}}}",
            HEAD + ", \"check\": {\"kind\": \"simulate\"}}",
            HEAD + ROWS + ", \"parts\": {\"allow\": []}}",
            HEAD + ROWS + ", \"parts\": {\"allow\": [{\"type\": \"NAND\", \"max\": -1}]}}",
            HEAD + ROWS + ", \"parts\": {\"max_total\": 0}}",
            HEAD + ROWS + ", \"parts\": {\"allow\": [{\"kind\": \"NAND\"}]}}",
            HEAD + ROWS + ", \"library\": {\"lessons\": [\"Ch1\"]}}",
            HEAD + ROWS + ", \"library\": {\"modules\": [{\"name\": \"q\", \"wires\": []}]}}",
            HEAD + ROWS + ", \"starter\": {\"format\": \"darchan-netlist\", \"version\": 1}}",
            HEAD + ROWS + ", \"hints\": [{\"text\": \"t\"}]}",
            HEAD + ROWS + ", \"hints\": [{\"kind\": \"wrong\", \"text\": \"t\"}]}",
            HEAD + ROWS + ", \"hints\": [{\"code\": \"N30\", \"text\": \"t\"}]}",
            HEAD + ROWS + ", \"hints\": [{\"port\": \"y\", \"text\": \"\"}]}",
            HEAD + ROWS + ", \"hints\": [{\"port\": \"y\", \"text\": \"t\", \"when\": 1}]}",
            HEAD + ROWS + ", \"unlocks\": [\"1x\"]}",
            HEAD + ROWS + ", \"meta\": []}",
    })
    void bothReject(String doc) throws IOException {
        assertNotEquals(List.of(), schema().validate(JsonParser.parse(doc)), doc);
        assertFalse(readerAccepts(doc), doc);
    }

    static List<String> rejectedHeaders() {
        return List.of(
                HEAD.replace("\"version\": 1", "\"version\": 2") + ROWS + "}",
                HEAD.replace("\"id\": \"t\"", "\"id\": \"T\"") + ROWS + "}",
                HEAD.replace("\"title\": \"T\"", "\"title\": \" \"") + ROWS + "}",
                HEAD.replace("\"chapter\": 1", "\"chapter\": 0") + ROWS + "}",
                HEAD.replace("\"dir\": \"in\"", "\"dir\": \"inout\"") + ROWS + "}",
                HEAD.replace("{\"name\": \"a\", \"dir\": \"in\"}", "{\"name\": \"a\", \"dir\": \"in\", \"width\": 65}") + ROWS + "}");
    }

    @ParameterizedTest
    @MethodSource("rejectedHeaders")
    void bothRejectBadHeaders(String doc) throws IOException {
        bothReject(doc);
    }

    @Test
    void onlyTheReaderLimitsValuesTo64Digits() throws IOException {
        String doc = HEAD + ", \"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0b" + "0".repeat(65) + "\"]]}}";
        assertEquals(List.of(), schema().validate(JsonParser.parse(doc)));
        assertFalse(readerAccepts(doc));
    }
}
