package com.darchan.lesson;

import com.darchan.netlist.Module;
import com.darchan.netlist.NetlistWriter;
import com.darchan.netlist.Port;
import com.darchan.netlist.json.JsonValue;
import com.darchan.netlist.json.JsonWriter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes the {@link Lesson} model as a lesson document in the canonical layout of {@code docs/LESSON_FORMAT.md}
 * (section 11): fixed member order, two-space indentation, one line per port, allowed part, row, step and hint,
 * defaults left out, embedded netlists in the netlist canonical layout. The output depends only on the model, so
 * {@code read(write(l)).equals(l)} and writing a canonical file gives back the same bytes.
 */
public final class LessonWriter {

    private LessonWriter() {
    }

    public static String write(Lesson lesson) {
        List<String> members = new ArrayList<>();
        members.add(member("format", JsonWriter.quote(Lesson.FORMAT)));
        members.add(member("version", Integer.toString(lesson.version())));
        members.add(member("id", JsonWriter.quote(lesson.id())));
        members.add(member("title", JsonWriter.quote(lesson.title())));
        members.add(member("chapter", Integer.toString(lesson.chapter())));
        if (!lesson.meta().isEmpty()) {
            members.add(member("meta", JsonWriter.compact(lesson.meta())));
        }
        members.add(member("goal", JsonWriter.quote(lesson.goal())));
        members.add(member("interface", lessonInterface(lesson.iface())));
        lesson.parts().ifPresent(p -> members.add(member("parts", parts(p))));
        lesson.starter().ifPresent(s -> members.add(member("starter", NetlistWriter.write(s, "  "))));
        if (!lesson.library().isEmpty()) {
            members.add(member("library", library(lesson.library())));
        }
        members.add(member("check", check(lesson.check())));
        if (!lesson.hints().isEmpty()) {
            members.add(member("hints", lines(lesson.hints().stream().map(LessonWriter::hint).toList(), "  ")));
        }
        if (!lesson.unlocks().isEmpty()) {
            members.add(member("unlocks", strings(lesson.unlocks())));
        }
        return object(members, "") + "\n";
    }

    public static void write(Lesson lesson, Path file) {
        try {
            Files.writeString(file, write(lesson), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }

    private static String lessonInterface(LessonInterface iface) {
        List<String> members = new ArrayList<>();
        members.add(member("module", JsonWriter.quote(iface.module())));
        iface.clock().ifPresent(c -> members.add(member("clock", JsonWriter.quote(c))));
        members.add(member("ports", lines(iface.ports().stream().map(LessonWriter::port).toList(), "    ")));
        return object(members, "  ");
    }

    private static String port(Port p) {
        JsonValue.Obj o = JsonValue.Obj.EMPTY.with("name", new JsonValue.Str(p.name()))
                .with("dir", new JsonValue.Str(p.direction().json()));
        if (p.width() != 1) {
            o = o.with("width", JsonValue.Num.of(p.width()));
        }
        return JsonWriter.compact(o);
    }

    private static String parts(PartRules rules) {
        List<String> members = new ArrayList<>();
        if (!rules.allow().isEmpty()) {
            List<String> limits = new ArrayList<>();
            for (PartRules.Limit l : rules.allow()) {
                JsonValue.Obj o = JsonValue.Obj.EMPTY.with("type", new JsonValue.Str(l.type()));
                if (l.max().isPresent()) {
                    o = o.with("max", JsonValue.Num.of(l.max().get()));
                }
                limits.add(JsonWriter.compact(o));
            }
            members.add(member("allow", lines(limits, "    ")));
        }
        rules.maxTotal().ifPresent(m -> members.add(member("max_total", Integer.toString(m))));
        return object(members, "  ");
    }

    private static String library(Library library) {
        List<String> members = new ArrayList<>();
        if (!library.lessons().isEmpty()) {
            members.add(member("lessons", strings(library.lessons())));
        }
        if (!library.modules().isEmpty()) {
            List<String> modules = new ArrayList<>();
            for (Module m : library.modules()) {
                modules.add(NetlistWriter.writeModule(m, "      "));
            }
            members.add(member("modules", lines(modules, "    ")));
        }
        return object(members, "  ");
    }

    private static String check(Check check) {
        List<String> members = new ArrayList<>();
        members.add(member("kind", JsonWriter.quote(check.kind())));
        switch (check) {
            case Check.TruthTable t -> {
                if (!t.inputs().isEmpty()) {
                    members.add(member("inputs", strings(t.inputs())));
                }
                if (!t.outputs().isEmpty()) {
                    members.add(member("outputs", strings(t.outputs())));
                }
                if (t.exhaustive()) {
                    members.add(member("rows", JsonWriter.quote("exhaustive")));
                } else {
                    members.add(member("rows", lines(t.rows().stream().map(r -> strings(r.stream()
                            .map(Value::toString).toList())).toList(), "    ")));
                }
            }
            case Check.Vectors v -> members.add(member("steps", lines(v.steps().stream().map(LessonWriter::step)
                    .toList(), "    ")));
            case Check.Compare c -> members.add(member("stimulus", switch (c.stimulus()) {
                case Check.Exhaustive e -> JsonWriter.quote("exhaustive");
                case Check.Random r -> "{\"seed\": " + r.seed() + ", \"steps\": " + r.steps() + "}";
            }));
        }
        check.reference().ifPresent(r -> members.add(member("reference", reference(r))));
        return object(members, "  ");
    }

    private static String step(Check.Step step) {
        JsonValue.Obj o = JsonValue.Obj.EMPTY;
        if (!step.set().isEmpty()) {
            o = o.with("set", assignments(step.set()));
        }
        if (step.tick()) {
            o = o.with("tick", new JsonValue.Bool(true));
        }
        if (!step.expect().isEmpty()) {
            o = o.with("expect", assignments(step.expect()));
        }
        return JsonWriter.compact(o);
    }

    private static JsonValue.Obj assignments(List<Check.Assignment> list) {
        JsonValue.Obj o = JsonValue.Obj.EMPTY;
        for (Check.Assignment a : list) {
            o = o.with(a.port(), new JsonValue.Str(a.value().toString()));
        }
        return o;
    }

    private static String reference(Reference reference) {
        return switch (reference) {
            case Reference.FromLibrary l -> {
                JsonValue.Obj o = JsonValue.Obj.EMPTY.with("library", new JsonValue.Str(l.library()));
                if (l.module().isPresent()) {
                    o = o.with("module", new JsonValue.Str(l.module().get()));
                }
                yield JsonWriter.compact(o);
            }
            case Reference.Inline i -> {
                List<String> members = new ArrayList<>();
                i.module().ifPresent(m -> members.add(member("module", JsonWriter.quote(m))));
                members.add(member("netlist", NetlistWriter.write(i.netlist(), "      ")));
                yield object(members, "    ");
            }
        };
    }

    private static String hint(Hint h) {
        JsonValue.Obj o = JsonValue.Obj.EMPTY;
        if (h.kind().isPresent()) {
            o = o.with("kind", new JsonValue.Str(h.kind().get().json()));
        }
        if (h.code().isPresent()) {
            o = o.with("code", new JsonValue.Str(h.code().get()));
        }
        if (h.port().isPresent()) {
            o = o.with("port", new JsonValue.Str(h.port().get()));
        }
        return JsonWriter.compact(o.with("text", new JsonValue.Str(h.text())));
    }

    // ---- layout -----------------------------------------------------------------------------------------------

    private static String member(String key, String value) {
        return JsonWriter.quote(key) + ": " + value;
    }

    private static String strings(List<String> values) {
        List<JsonValue> items = new ArrayList<>();
        for (String v : values) {
            items.add(new JsonValue.Str(v));
        }
        return JsonWriter.compact(new JsonValue.Arr(items));
    }

    /** an object with one member per line; {@code indent} is the indentation of its closing brace */
    private static String object(List<String> members, String indent) {
        return "{\n" + indent + "  " + String.join(",\n" + indent + "  ", members) + "\n" + indent + "}";
    }

    /** an array with one item per line; {@code indent} is the indentation of its closing bracket */
    private static String lines(List<String> items, String indent) {
        return "[\n" + indent + "  " + String.join(",\n" + indent + "  ", items) + "\n" + indent + "]";
    }
}
