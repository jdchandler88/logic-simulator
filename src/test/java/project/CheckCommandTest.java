package project;

import com.darchan.lesson.LessonReader;
import com.darchan.lesson.LessonWriter;
import com.darchan.netlist.json.JsonParser;
import com.darchan.netlist.json.JsonValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** {@code App check LESSON.json SOLUTION.json [--json]}: exit codes and output, in the style of {@link AppTest}. */
class CheckCommandTest {

    static final Path LESSONS = Path.of("src/main/resources/lessons");
    static final Path SOLUTIONS = Path.of("src/test/resources/lessons");

    @TempDir
    Path dir;

    private String out;
    private String err;

    private int run(String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = App.run(args, new PrintStream(o, true, StandardCharsets.UTF_8),
                new PrintStream(e, true, StandardCharsets.UTF_8));
        out = o.toString(StandardCharsets.UTF_8);
        err = e.toString(StandardCharsets.UTF_8);
        return code;
    }

    private static String lesson(String id) {
        return LESSONS.resolve(id + ".json").toString();
    }

    private static String solution(String id, String name) {
        return SOLUTIONS.resolve(id).resolve(name + ".json").toString();
    }

    private Path file(String name, String text) throws IOException {
        Path p = dir.resolve(name);
        Files.writeString(p, text);
        return p;
    }

    @Test
    void aPassingSolutionExitsWithZero() {
        assertEquals(App.OK, run("check", lesson("ch2-full-adder"), solution("ch2-full-adder", "solution")));
        assertEquals("""
                PASS ch2-full-adder: Passed: your circuit matches the reference for 32 random steps (seed 2026).
                parts: 3 (OR 1, half_adder 2); per module: full_adder: OR 1, half_adder 2
                """, out);
        assertEquals("", err);
    }

    @Test
    void aFailingSolutionPrintsTheFeedbackAndExitsWithOne() {
        assertEquals(App.FAILED, run("check", lesson("ch1-not"), solution("ch1-not", "wrong-unconnected")));
        assertTrue(out.startsWith("FAIL ch1-not at the check stage: 1 of 2 rows is wrong; the first is row 2.\n"
                + "error unknown_value y: At row 2 (a=1), output y is X but 0 was expected.\n"), out);
        assertTrue(out.contains("\n  waveform:\n    row         1  2\n"), out);
        assertEquals("", err);
        assertEquals(App.FAILED, run("check", lesson("ch1-and-or"), solution("ch1-and-or", "wrong-too-many")));
        assertTrue(out.startsWith("FAIL ch1-and-or at the parts stage: Your circuit uses more parts than this lesson"
                + " allows.\n"), out);
    }

    @Test
    void jsonOutputIsTheResultDocument() {
        assertEquals(App.FAILED, run("check", "--json", lesson("ch3-register"), solution("ch3-register",
                "wrong-no-enable")));
        JsonValue.Obj doc = (JsonValue.Obj) JsonParser.parse(out);
        assertEquals(new JsonValue.Str("darchan-check-result"), doc.get("format").orElseThrow());
        assertEquals(new JsonValue.Bool(false), doc.get("passed").orElseThrow());
        assertEquals(new JsonValue.Str("check"), doc.get("stage").orElseThrow());
        assertEquals(App.OK, run("check", lesson("ch3-register"), solution("ch3-register", "solution"), "--json"));
        assertTrue(out.contains("\"passed\": true,\n"), out);
    }

    @Test
    void aSolutionThatIsNotANetlistIsAFailedCheck() throws IOException {
        Path junk = file("junk.json", "{\"format\": \"darchan-lesson\"}");
        assertEquals(App.FAILED, run("check", lesson("ch1-not"), junk.toString()));
        assertTrue(out.startsWith("FAIL ch1-not at the read stage: Your file could not be read as a circuit.\n"),
                out);
    }

    @Test
    void badCommandLinesAreUsageErrors() {
        assertEquals(App.USAGE, run("check"));
        assertEquals("check needs a lesson file and a solution file\n" + CheckCommand.USAGE + "\n", err);
        assertEquals(App.USAGE, run("check", "a.json"));
        assertEquals(App.USAGE, run("check", "a.json", "b.json", "c.json"));
        assertEquals("check takes two files, a lesson and a solution\n" + CheckCommand.USAGE + "\n", err);
        assertEquals(App.USAGE, run("check", "a.json", "b.json", "--verbose"));
        assertEquals("unknown option --verbose for check\n" + CheckCommand.USAGE + "\n", err);
        assertEquals("", out);
    }

    @Test
    void unreadableFilesAreUsageErrors() {
        String missing = dir.resolve("missing.json").toString();
        assertEquals(App.USAGE, run("check", missing, solution("ch1-not", "solution")));
        assertEquals("error: cannot read " + missing + "\n", err);
        assertEquals(App.USAGE, run("check", lesson("ch1-not"), missing));
        assertEquals("error: cannot read " + missing + "\n", err);
        assertEquals("", out);
    }

    @Test
    void malformedOrInvalidLessonsAreUsageErrors() throws IOException {
        Path malformed = file("bad.json", "{\"format\": \"darchan-lesson\", \"version\": 1, \"titel\": \"x\"}");
        assertEquals(App.USAGE, run("check", malformed.toString(), solution("ch1-not", "solution")));
        assertEquals("error: " + malformed + " is not a usable lesson: titel: the document has an unknown member"
                + " \"titel\". Did you mean \"title\"?\n", err);
        String text = Files.readString(LESSONS.resolve("ch1-and-or.json")).replace("\"ch1-not\"", "\"ch1-gone\"");
        Path invalid = file("invalid.json", text);
        assertEquals(App.USAGE, run("check", invalid.toString(), solution("ch1-and-or", "solution")));
        assertTrue(err.startsWith("error: lesson ch1-and-or has "), err);
        assertTrue(err.contains("library.lessons[0]: there is no lesson \"ch1-gone\"."), err);
    }

    @Test
    void earlierLessonsAreLookedUpNextToTheLesson() throws IOException {
        // a copy of ch1-not that unlocks nothing: ch1-and-or next to it no longer gets its not_gate
        String not = Files.readString(LESSONS.resolve("ch1-not.json"));
        var l = LessonReader.read(not);
        var changed = new com.darchan.lesson.Lesson(l.version(), l.id(), l.title(), l.chapter(), l.meta(), l.goal(),
                l.iface(), l.parts(), l.starter(), l.library(), l.check(), l.hints(), java.util.List.of());
        LessonWriter.write(changed, dir.resolve("ch1-not.json"));
        Path andOr = file("ch1-and-or.json", Files.readString(LESSONS.resolve("ch1-and-or.json")));
        assertEquals(App.USAGE, run("check", andOr.toString(), solution("ch1-and-or", "solution")));
        assertTrue(err.contains("library.lessons[0]: lesson ch1-not unlocks nothing"), err);
    }
}
