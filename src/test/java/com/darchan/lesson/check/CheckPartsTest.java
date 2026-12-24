package com.darchan.lesson.check;

import com.darchan.lesson.Check;
import com.darchan.lesson.FeedbackKind;
import com.darchan.lesson.Hint;
import com.darchan.lesson.Value;
import com.darchan.netlist.Direction;
import com.darchan.netlist.Port;
import com.darchan.netlist.Severity;
import com.darchan.netlist.elaborate.Elaborator;
import com.darchan.netlist.NetlistReader;
import com.darchan.physical.signal.ISignalChangeListener;
import com.darchan.physical.signal.LogicValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.darchan.lesson.TestLessons.*;
import static org.junit.jupiter.api.Assertions.*;

/** The checker's building blocks: output comparison, hints, stimulus, the input clock, the result's parts. */
class CheckPartsTest {

    @ParameterizedTest
    @CsvSource({"0, 0, OK", "1, 0, WRONG", "0, X, UNKNOWN", "1, Z, UNKNOWN", "X, X, OK", "X, Z, WRONG", "Z, 1, WRONG",
            "-, X, OK", "0b1-0, 0b110, OK", "0b1-0, 0b011, WRONG", "0b10, 0b1X, UNKNOWN", "0b0X, 0b1X, WRONG",
            "0, 0b000, OK", "0, 0b0Z0, UNKNOWN"})
    void outputsAreComparedBitByBit(String expected, String actual, OutputCheck.Status status) {
        OutputCheck c = OutputCheck.of("y", Value.parse(expected), Value.parse(actual));
        assertEquals(status, c.status());
        assertEquals(status == OutputCheck.Status.OK, c.ok());
        assertEquals(Value.parse(expected).expand(Value.parse(actual).length()), c.expected());
        assertEquals(status.name().toLowerCase(), status.json());
    }

    static Hint hint(FeedbackKind kind, String code, String port, String text) {
        return new Hint(Optional.ofNullable(kind), Optional.ofNullable(code), Optional.ofNullable(port), text);
    }

    @Test
    void theMostSpecificHintWinsThenTheFirst() {
        List<Hint> hints = List.of(hint(FeedbackKind.WRONG_VALUE, null, null, "kind"),
                hint(FeedbackKind.WRONG_VALUE, null, "y", "kind+port"),
                hint(null, null, "y", "port"),
                hint(FeedbackKind.WRONG_VALUE, null, "y", "kind+port again"),
                hint(FeedbackKind.INVALID_NETLIST, "NL030", null, "kind+code"),
                hint(null, "NL030", null, "code"));
        Hints.Context none = Hints.Context.NONE;
        assertEquals("kind+port", Hints.resolve(hints, FeedbackKind.WRONG_VALUE, Optional.empty(), List.of("z", "y"),
                none));
        assertEquals("kind", Hints.resolve(hints, FeedbackKind.WRONG_VALUE, Optional.empty(), List.of("z"), none));
        assertEquals("port", Hints.resolve(hints, FeedbackKind.UNKNOWN_VALUE, Optional.empty(), List.of("y"), none));
        assertEquals("kind+code", Hints.resolve(hints, FeedbackKind.INVALID_NETLIST, Optional.of("NL030"), List.of(),
                none));
        assertEquals("code", Hints.resolve(hints, FeedbackKind.NETLIST_NOTE, Optional.of("NL030"), List.of(), none));
        assertEquals(FeedbackKind.NETLIST_NOTE.fallbackHint(), Hints.resolve(hints, FeedbackKind.NETLIST_NOTE,
                Optional.of("NL031"), List.of(), none));
        assertEquals(FeedbackKind.OSCILLATION.fallbackHint(), Hints.resolve(List.of(), FeedbackKind.OSCILLATION,
                Optional.empty(), List.of(), none));
    }

    @Test
    void placeholdersAreFilledFromTheItem() {
        Hints.Context c = new Hints.Context(List.of(new Check.Assignment("a", Value.parse("1")),
                new Check.Assignment("b", Value.parse("0b01"))), List.of(OutputCheck.of("y", Value.parse("0"),
                Value.parse("X")), OutputCheck.of("z", Value.parse("1"), Value.parse("0"))), Optional.of(4),
                Optional.of(2));
        String all = "{port} {expected} {actual} {inputs} {step} {cycle} {other} $1 \\";
        assertEquals("y 0 X a=1, b=0b01 4 2 {other} $1 \\", Hints.fill(all, Optional.of("y"), c));
        assertEquals("z 1 0", Hints.fill("{port} {expected} {actual}", Optional.of("z"), c));
        assertEquals("? ? ? ? ? ?", Hints.fill("{port} {expected} {actual} {inputs} {step} {cycle}",
                Optional.empty(), Hints.Context.NONE));
        Hints.Context noClock = new Hints.Context(List.of(), List.of(), Optional.of(3), Optional.empty());
        assertEquals("3", Hints.fill("{cycle}", Optional.empty(), noClock));
        // a hint keyed by a port speaks about that port, even when another output failed first
        List<Hint> hints = List.of(hint(null, null, "z", "{port} is {actual}"));
        assertEquals("z is 0", Hints.resolve(hints, FeedbackKind.WRONG_VALUE, Optional.empty(), List.of("y", "z"), c));
        assertEquals("y: unknown", Hints.resolve(List.of(hint(FeedbackKind.UNKNOWN_VALUE, null, null,
                "{port}: unknown")), FeedbackKind.UNKNOWN_VALUE, Optional.empty(), List.of("y", "z"), c));
    }

    static final Port A = new Port("a", Direction.IN, 1);
    static final Port B = new Port("b", Direction.IN, 2);

    @Test
    void exhaustiveStimulusCountsWithTheFirstInputMostSignificant() {
        List<List<Check.Assignment>> s = Stimuli.exhaustive(List.of(A, B));
        assertEquals(8, s.size());
        assertEquals("a=0, b=0b00", Hints.inputs(s.get(0)));
        assertEquals("a=0, b=0b01", Hints.inputs(s.get(1)));
        assertEquals("a=1, b=0b10", Hints.inputs(s.get(6)));
        assertEquals(List.of(List.of()), Stimuli.exhaustive(List.of()));
        assertThrows(IllegalArgumentException.class, () -> Stimuli.exhaustive(List.of(new Port("w", Direction.IN,
                31))));
    }

    @Test
    void randomStimulusIsSplitMix64MaskedToEachInput() {
        Stimuli.SplitMix64 rng = new Stimuli.SplitMix64(0);
        assertEquals(0xE220A8397B1DCDAFL, rng.next());
        assertEquals(0x6E789E6AA1B965F4L, rng.next());
        assertEquals(0x06C45D188009454FL, rng.next());
        List<List<Check.Assignment>> s = Stimuli.random(List.of(A, B), 0, 2);
        // 0xE220A8397B1DCDAF ends in ...1111 (a=1), 0x6E789E6AA1B965F4 in ...00 (b=0b00), 0x06C45D188009454F in 1 ...
        assertEquals("a=1, b=0b00", Hints.inputs(s.get(0)));
        assertEquals(Value.parse("1"), s.get(1).get(0).value());
        assertEquals(Stimuli.random(List.of(A, B), 42, 100), Stimuli.random(List.of(A, B), 42, 100));
        assertNotEquals(Stimuli.random(List.of(A, B), 42, 100), Stimuli.random(List.of(A, B), 43, 100));
        assertEquals(List.of(), Stimuli.random(List.of(A), 1, 0));
    }

    @Test
    void theInputClockStartsLowAndToggles() {
        var circuit = Elaborator.elaborate(NetlistReader.read(netlist(module("m", "c:in,y:out",
                inst("b", "BUF", "in=c,out=y")))), "m", LessonChecker.ROOT);
        InputClock clock = new InputClock(circuit, "c");
        assertEquals(LogicValue.ZERO, clock.getValue());
        assertFalse(clock.isOn());
        int[] changes = new int[1];
        ISignalChangeListener l = (from, to) -> changes[0]++;
        clock.addSignalChangeListener(l);
        clock.tick();
        assertTrue(clock.isOn());
        assertEquals("1", circuit.read("y").bits());
        clock.tick();
        assertFalse(clock.isOn());
        clock.removeSignalChangeListener(l);
        clock.tick();
        assertEquals(2, changes[0]);
    }

    @Test
    void resultRecordsAndTheirParts() {
        Feedback note = Feedback.of(FeedbackKind.NETLIST_NOTE, Severity.INFO, "m", "h", Optional.empty(),
                Optional.empty());
        Feedback error = Feedback.of(FeedbackKind.WRONG_INTERFACE, Severity.ERROR, "m", "h", Optional.empty(),
                Optional.empty());
        CheckResult r = new CheckResult("l", false, Stage.INTERFACE, "msg", Optional.empty(), Optional.empty(),
                List.of(error, note), 0);
        assertEquals(List.of(error), r.errors());
        assertEquals(List.of("read", "validate", "interface", "parts", "elaborate", "check"),
                java.util.Arrays.stream(Stage.values()).map(Stage::json).toList());
        PartCount p = new PartCount(2, Map.of("NAND", 2), Map.of("m", Map.of("NAND", 2)));
        assertEquals(2, p.count("NAND"));
        assertEquals(0, p.count("NOR"));
        assertThrows(NullPointerException.class, () -> new Feedback(null, Severity.ERROR, "", "", Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), List.of(), List.of(), Optional.empty()));
    }
}
