package com.darchan.lesson.check;

import com.darchan.lesson.Catalog;
import com.darchan.lesson.Check;
import com.darchan.lesson.FeedbackKind;
import com.darchan.lesson.Value;
import com.darchan.netlist.Direction;
import com.darchan.netlist.Severity;
import com.darchan.netlist.json.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** {@link CheckReport} (text) and {@link CheckResultWriter} (JSON). */
class CheckOutputTest {

    static CheckResult sample(String lesson, String solution) throws Exception {
        return LessonChecker.check(Catalog.resources().lesson(lesson).orElseThrow(), Files.readString(Path.of(
                "src/test/resources/lessons", lesson, solution + ".json")), Catalog.resources());
    }

    @Test
    void aClockedFailureShowsTheClockRowAndTheCycle() throws Exception {
        CheckResult r = sample("ch3-register", "wrong-no-enable");
        String text = CheckReport.format(r);
        assertTrue(text.startsWith("FAIL ch3-register at the check stage: 4 of 8 steps are wrong; the first is step"
                + " 3.\nerror wrong_value q: At step 3 (after clock cycle 2; en=0, d=0), output q is 0 but 1 was"
                + " expected.\n"), text);
        assertTrue(text.contains("""
                  waveform:
                    step        1  2     3
                    clock       -  tick  tick
                    en          0  1     0
                    d           0  1     0
                    q           0  1     0
                    q expected  0  1     1
                """), text);
        String json = CheckResultWriter.write(r);
        assertTrue(json.contains("\"wave\": {\"steps\": [1, 2, 3], \"ticks\": [false, true, true], \"signals\":"), json);
        assertTrue(json.contains("\"cycle\": 2,"), json);
        assertTrue(json.endsWith("  \"omitted\": 0\n}\n"), json);
        JsonParser.parse(json);
    }

    @Test
    void omittedItemsAndEmptyPartCounts() {
        Feedback note = Feedback.of(FeedbackKind.NETLIST_NOTE, Severity.INFO, "a \"note\"", "h", Optional.of("NL034"),
                Optional.empty());
        Map<String, Map<String, Integer>> modules = new LinkedHashMap<>();
        modules.put("m", Map.of());
        CheckResult r = new CheckResult("l", true, Stage.CHECK, "Passed.", Optional.empty(), Optional.of(
                new PartCount(0, Map.of(), modules)), List.of(note), 1);
        assertEquals("""
                PASS l: Passed.
                info netlist_note NL034: a "note"
                  hint: h
                (1 more item not shown)
                parts: 0; per module: m: none
                """, CheckReport.format(r));
        CheckResult two = new CheckResult("l", false, Stage.VALIDATE, "Bad.", Optional.empty(), Optional.empty(),
                List.of(), 2);
        assertEquals("FAIL l at the validate stage: Bad.\n(2 more items not shown)\n", CheckReport.format(two));
        assertEquals("""
                {
                  "format": "darchan-check-result",
                  "version": 1,
                  "lesson": "l",
                  "passed": true,
                  "stage": "check",
                  "message": "Passed.",
                  "parts": {"total": 0, "types": {}, "modules": {"m": {}}},
                  "items": [
                    {
                      "kind": "netlist_note",
                      "severity": "info",
                      "message": "a \\"note\\"",
                      "hint": "h",
                      "code": "NL034"
                    }
                  ],
                  "omitted": 1
                }
                """, CheckResultWriter.write(r));
        assertTrue(CheckResultWriter.write(two).contains("  \"items\": [],\n"));
    }

    @Test
    void waveformValuesAreWrittenInLiteralSyntax() {
        Waveform w = new Waveform(List.of(7), List.of(), List.of(new Waveform.Signal("b", Direction.IN,
                List.of(Value.parse("0b1x")), List.of())));
        Feedback f = new Feedback(FeedbackKind.WRONG_VALUE, Severity.ERROR, "m", "h", Optional.empty(),
                Optional.of("y"), Optional.of(7), Optional.empty(), List.of(new Check.Assignment("b",
                Value.parse("0b1x"))), List.of(), Optional.of(w));
        CheckResult r = new CheckResult("l", false, Stage.CHECK, "x", Optional.of(new CheckResult.Steps("step", 9, 7,
                1)), Optional.empty(), List.of(f), 0);
        String json = CheckResultWriter.write(r);
        assertTrue(json.contains("\"inputs\": {\"b\": \"0b1X\"},"), json);
        assertTrue(json.contains("\"wave\": {\"steps\": [7], \"signals\": [{\"name\": \"b\", \"dir\": \"in\","
                + " \"values\": [\"0b1X\"]}]}"), json);
        assertTrue(CheckReport.format(r).contains("    step  7\n    b     0b1X\n"), CheckReport.format(r));
    }
}
