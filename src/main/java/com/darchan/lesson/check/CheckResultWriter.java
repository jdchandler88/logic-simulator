package com.darchan.lesson.check;

import com.darchan.lesson.Check;
import com.darchan.lesson.Value;
import com.darchan.netlist.json.JsonValue;
import com.darchan.netlist.json.JsonWriter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Writes a {@link CheckResult} as the JSON document of {@code docs/LESSON_FORMAT.md}, section 9.3: the result's
 * members one per line, each feedback item an object with one member per line, everything inside them on one line.
 * Members that do not apply are left out. Deterministic.
 */
public final class CheckResultWriter {

    private CheckResultWriter() {
    }

    public static String write(CheckResult r) {
        List<String> members = new ArrayList<>();
        members.add(member("format", str(CheckResult.FORMAT)));
        members.add(member("version", JsonValue.Num.of(CheckResult.VERSION)));
        members.add(member("lesson", str(r.lesson())));
        members.add(member("passed", new JsonValue.Bool(r.passed())));
        members.add(member("stage", str(r.stage().json())));
        members.add(member("message", str(r.message())));
        r.steps().ifPresent(s -> members.add(member("steps", JsonValue.Obj.EMPTY.with("unit", str(s.unit())).with("total", num(s.total()))
                .with("run", num(s.run())).with("failed", num(s.failed())))));
        r.parts().ifPresent(p -> members.add(member("parts", parts(p))));
        List<String> items = new ArrayList<>();
        for (Feedback f : r.items()) {
            items.add(item(f));
        }
        members.add("\"items\": " + (items.isEmpty() ? "[]" : "[\n    " + String.join(",\n    ", items) + "\n  ]"));
        members.add(member("omitted", num(r.omitted())));
        return "{\n  " + String.join(",\n  ", members) + "\n}\n";
    }

    private static JsonValue parts(PartCount p) {
        JsonValue.Obj modules = JsonValue.Obj.EMPTY;
        for (Map.Entry<String, Map<String, Integer>> e : p.byModule().entrySet()) {
            modules = modules.with(e.getKey(), counts(e.getValue()));
        }
        return JsonValue.Obj.EMPTY.with("total", num(p.total())).with("types", counts(p.byType()))
                .with("modules", modules);
    }

    private static JsonValue.Obj counts(Map<String, Integer> counts) {
        JsonValue.Obj o = JsonValue.Obj.EMPTY;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            o = o.with(e.getKey(), num(e.getValue()));
        }
        return o;
    }

    private static String item(Feedback f) {
        List<String> members = new ArrayList<>();
        members.add(member("kind", str(f.kind().json())));
        members.add(member("severity", str(f.severity().label())));
        members.add(member("message", str(f.message())));
        members.add(member("hint", str(f.hint())));
        f.code().ifPresent(c -> members.add(member("code", str(c))));
        f.location().ifPresent(l -> members.add(member("location", str(l))));
        f.step().ifPresent(s -> members.add(member("step", num(s))));
        f.cycle().ifPresent(c -> members.add(member("cycle", num(c))));
        if (!f.inputs().isEmpty()) {
            JsonValue.Obj inputs = JsonValue.Obj.EMPTY;
            for (Check.Assignment a : f.inputs()) {
                inputs = inputs.with(a.port(), str(a.value().toString()));
            }
            members.add(member("inputs", inputs));
        }
        if (!f.outputs().isEmpty()) {
            List<JsonValue> outputs = new ArrayList<>();
            for (OutputCheck o : f.outputs()) {
                outputs.add(JsonValue.Obj.EMPTY.with("port", str(o.port())).with("expected",
                        str(o.expected().toString())).with("actual", str(o.actual().toString()))
                        .with("status", str(o.status().json())));
            }
            members.add(member("outputs", new JsonValue.Arr(outputs)));
        }
        f.wave().ifPresent(w -> members.add(member("wave", wave(w))));
        return "{\n      " + String.join(",\n      ", members) + "\n    }";
    }

    private static JsonValue wave(Waveform w) {
        JsonValue.Obj o = JsonValue.Obj.EMPTY.with("steps", new JsonValue.Arr(w.steps().stream()
                .map(s -> (JsonValue) num(s)).toList()));
        if (!w.ticks().isEmpty()) {
            o = o.with("ticks", new JsonValue.Arr(w.ticks().stream().map(t -> (JsonValue) new JsonValue.Bool(t))
                    .toList()));
        }
        List<JsonValue> signals = new ArrayList<>();
        for (Waveform.Signal s : w.signals()) {
            JsonValue.Obj so = JsonValue.Obj.EMPTY.with("name", str(s.name())).with("dir", str(s.direction().json()))
                    .with("values", values(s.values()));
            if (!s.expected().isEmpty()) {
                so = so.with("expected", values(s.expected()));
            }
            signals.add(so);
        }
        return o.with("signals", new JsonValue.Arr(signals));
    }

    private static JsonValue values(List<Value> values) {
        return new JsonValue.Arr(values.stream().map(v -> (JsonValue) str(v.toString())).toList());
    }

    private static String member(String key, JsonValue value) {
        return JsonWriter.quote(key) + ": " + JsonWriter.compact(value);
    }

    private static JsonValue.Str str(String s) {
        return new JsonValue.Str(s);
    }

    private static JsonValue.Num num(long n) {
        return JsonValue.Num.of(n);
    }
}
