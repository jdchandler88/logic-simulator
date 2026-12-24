package com.darchan.lesson;

import com.darchan.lesson.check.CheckResult;
import com.darchan.lesson.check.Feedback;
import com.darchan.lesson.check.LessonChecker;
import com.darchan.lesson.check.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The built-in lessons ({@code src/main/resources/lessons}) and their solutions ({@code src/test/resources/lessons/ID}):
 * every lesson is canonical, valid and passed by its reference solution and by its reference, and every deliberately
 * wrong solution fails at the expected stage, with the expected kind, first failing step and hint.
 */
class SampleLessonsTest {

    static final Path LESSONS = Path.of("src/main/resources/lessons");
    static final Path SOLUTIONS = Path.of("src/test/resources/lessons");

    static List<Path> lessonFiles() throws IOException {
        try (Stream<Path> s = Files.list(LESSONS)) {
            return s.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
    }

    @Test
    void thereAreLessonsForTheFirstThreeChapters() throws IOException {
        List<Integer> chapters = new ArrayList<>();
        for (Path f : lessonFiles()) {
            chapters.add(LessonReader.read(f).chapter());
        }
        assertTrue(chapters.containsAll(List.of(1, 2, 3)), chapters::toString);
        assertTrue(chapters.size() >= 5, chapters::toString);
    }

    @ParameterizedTest
    @MethodSource("lessonFiles")
    void readingAndWritingGivesIdenticalOutput(Path file) throws IOException {
        String text = Files.readString(file);
        Lesson lesson = LessonReader.read(text);
        assertEquals(text, LessonWriter.write(lesson), file + " is not in canonical layout");
        assertEquals(lesson, LessonReader.read(LessonWriter.write(lesson)));
    }

    @ParameterizedTest
    @MethodSource("lessonFiles")
    void isValidAndNamedAfterItsId(Path file) {
        Lesson lesson = LessonReader.read(file);
        assertEquals(lesson.id() + ".json", file.getFileName().toString());
        assertEquals(List.of(), LessonValidator.validate(lesson, Catalog.resources()));
        assertEquals(Optional.of(lesson), Catalog.resources().lesson(lesson.id()));
    }

    @ParameterizedTest
    @MethodSource("lessonFiles")
    void validatesAgainstItsOwnReferenceSolution(Path file) throws IOException {
        Lesson lesson = LessonReader.read(file);
        String solution = Files.readString(SOLUTIONS.resolve(lesson.id()).resolve("solution.json"));
        CheckResult r = LessonChecker.check(lesson, solution, Catalog.resources());
        assertTrue(r.passed(), () -> r.items().toString());
        assertEquals(Stage.CHECK, r.stage());
        assertEquals(List.of(), r.errors());
        assertTrue(r.message().startsWith("Passed: "), r.message());
    }

    @ParameterizedTest
    @MethodSource("lessonFiles")
    void itsReferencePassesItsOwnCheck(Path file) {
        Lesson lesson = LessonReader.read(file);
        CheckResult r = LessonChecker.selfCheck(lesson, Catalog.resources());
        assertTrue(r.passed(), () -> r.items().toString());
    }

    @ParameterizedTest
    @MethodSource("lessonFiles")
    void hasAtLeastTwoWrongSolutions(Path file) throws IOException {
        String id = LessonReader.read(file).id();
        try (Stream<Path> s = Files.list(SOLUTIONS.resolve(id))) {
            assertTrue(s.filter(p -> p.getFileName().toString().startsWith("wrong-")).count() >= 2, id);
        }
    }

    /** every wrong solution in src/test/resources/lessons is listed in {@link #wrongSolutionFailsAsExpected} */
    @Test
    void everyWrongSolutionHasAnExpectation() throws IOException {
        List<String> listed = List.of("ch1-not/wrong-unconnected", "ch1-not/wrong-not-gate",
                "ch1-and-or/wrong-nand-for-and", "ch1-and-or/wrong-too-many", "ch1-and-or/wrong-port-name",
                "ch2-half-adder/wrong-carry-or", "ch2-half-adder/wrong-sum-width",
                "ch2-full-adder/wrong-cin-unconnected", "ch2-full-adder/wrong-xor", "ch3-register/wrong-no-enable",
                "ch3-register/wrong-dff-primitive", "ch3-register/wrong-q-direction");
        List<String> found = new ArrayList<>();
        try (Stream<Path> s = Files.walk(SOLUTIONS)) {
            s.filter(p -> p.getFileName().toString().startsWith("wrong-")).forEach(p -> found.add(
                    p.getParent().getFileName() + "/" + p.getFileName().toString().replace(".json", "")));
        }
        assertEquals(listed.stream().sorted().toList(), found.stream().sorted().toList());
    }

    @ParameterizedTest(name = "{0}/{1}")
    @CsvSource(delimiter = '|', textBlock = """
            ch1-not        | wrong-unconnected     | CHECK     | UNKNOWN_VALUE   | 2 | Output y is X when a=1. An X usually means a gate input is not connected: connect both inputs of your NAND gate to a.
            ch1-not        | wrong-not-gate        | PARTS     | DISALLOWED_PART |   | This lesson is about making NOT yourself, so only NAND gates are allowed.
            ch1-and-or     | wrong-nand-for-and    | CHECK     | WRONG_VALUE     | 1 | y_and should be 0 when a=0, b=0, but it is 1. A NAND gate gives the opposite of AND: what could you put after it?
            ch1-and-or     | wrong-too-many        | PARTS     | TOO_MANY_PARTS  |   | AND takes 2 parts and OR takes 3, so 5 are enough. Look for a gate that undoes another one.
            ch1-and-or     | wrong-port-name       | INTERFACE | WRONG_INTERFACE |   | The module needs exactly the ports a, b, y_and and y_or, spelled like that.
            ch2-half-adder | wrong-carry-or        | CHECK     | WRONG_VALUE     | 2 | carry is 1 when a=0, b=1, but it should be 0: there is a carry only when both bits are 1.
            ch2-half-adder | wrong-sum-width       | INTERFACE | WRONG_INTERFACE |   | The half adder has four 1-bit ports: inputs a and b, outputs sum and carry.
            ch2-full-adder | wrong-cin-unconnected | CHECK     | UNKNOWN_VALUE   | 1 | sum is X at step 1 (a=1, b=1, cin=0). Is every input of your half adders connected? cin must go into the second half adder.
            ch2-full-adder | wrong-xor             | PARTS     | DISALLOWED_PART |   | Build the full adder from your half adders (at most 2) and one OR gate.
            ch3-register   | wrong-no-enable       | CHECK     | WRONG_VALUE     | 3 | At step 3 (after clock cycle 2, en=0, d=0) q is 0 but should be 1. On a clock cycle with en=0 the register keeps its value: then the flip-flop must load its own output q again.
            ch3-register   | wrong-dff-primitive   | PARTS     | DISALLOWED_PART |   | Use the dff part this lesson gives you, and build the enable from gates in front of it.
            ch3-register   | wrong-q-direction     | INTERFACE | WRONG_INTERFACE |   | The lesson needs a module with exactly the ports it lists: the same names, directions and widths.
            """)
    void wrongSolutionFailsAsExpected(String lessonId, String solution, Stage stage, FeedbackKind kind, Integer step,
                                      String hint) throws IOException {
        Lesson lesson = Catalog.resources().lesson(lessonId).orElseThrow();
        CheckResult r = LessonChecker.check(lesson, Files.readString(SOLUTIONS.resolve(lessonId)
                .resolve(solution + ".json")), Catalog.resources());
        assertFalse(r.passed());
        assertEquals(stage, r.stage());
        Feedback first = r.items().get(0);
        assertEquals(kind, first.kind(), first::toString);
        assertEquals(Optional.ofNullable(step), first.step());
        assertEquals(hint, first.hint());
        assertEquals(step != null, first.wave().isPresent());
        assertEquals(step != null, r.steps().isPresent());
    }

    @Test
    void theUnconnectedInputIsAlsoReportedAsANoteWithItsOwnHint() throws IOException {
        Lesson lesson = Catalog.resources().lesson("ch1-not").orElseThrow();
        CheckResult r = LessonChecker.check(lesson, Files.readString(SOLUTIONS.resolve("ch1-not/wrong-unconnected.json")),
                Catalog.resources());
        Feedback note = r.items().get(1);
        assertEquals(FeedbackKind.NETLIST_NOTE, note.kind());
        assertEquals(Optional.of("NL030"), note.code());
        assertEquals(Optional.of("not_gate/n1.in1"), note.location());
        assertEquals("A NAND input that is not connected reads as X (unknown). Connect it to a as well.", note.hint());
        assertEquals(2, r.items().size());
    }
}
