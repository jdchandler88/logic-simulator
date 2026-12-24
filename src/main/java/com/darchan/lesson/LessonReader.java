package com.darchan.lesson;

import com.darchan.netlist.Direction;
import com.darchan.netlist.Module;
import com.darchan.netlist.Names;
import com.darchan.netlist.Netlist;
import com.darchan.netlist.NetlistFormatException;
import com.darchan.netlist.NetlistReader;
import com.darchan.netlist.Port;
import com.darchan.netlist.json.JsonParser;
import com.darchan.netlist.json.JsonSyntaxException;
import com.darchan.netlist.json.JsonValue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads lesson documents ({@code docs/LESSON_FORMAT.md}) into the {@link Lesson} model.
 *
 * <p>Like the netlist reader it checks what the JSON Schema ({@code docs/schema/lesson.schema.json}) checks:
 * well-formed JSON, the document structure, member types, ids and names, widths, the value syntax, and embedded
 * netlists (read with {@link NetlistReader}). It stops at the first problem and throws {@link LessonFormatException}
 * with the JSON path. Whether the lesson makes sense (columns that are ports, values as wide as their ports, a
 * reference that matches the interface ...) is checked by {@link LessonValidator}. Unknown members are rejected,
 * except inside {@code meta} and inside embedded netlists' {@code meta}.
 */
public final class LessonReader {

    /** lesson ids: lower-case letters, digits, {@code -} and {@code _}, starting with a letter or digit */
    public static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]*");

    /** most steps of a random stimulus */
    public static final int MAX_RANDOM_STEPS = 1_000_000;

    private static final Pattern CODE = Pattern.compile("NL[0-9]{3}");

    private static final Set<String> DOCUMENT_KEYS = Set.of("format", "version", "id", "title", "chapter", "meta",
            "goal", "interface", "parts", "starter", "library", "check", "hints", "unlocks");
    private static final Set<String> INTERFACE_KEYS = Set.of("module", "clock", "ports");
    private static final Set<String> PORT_KEYS = Set.of("name", "dir", "width");
    private static final Set<String> PARTS_KEYS = Set.of("allow", "max_total");
    private static final Set<String> LIMIT_KEYS = Set.of("type", "max");
    private static final Set<String> LIBRARY_KEYS = Set.of("lessons", "modules");
    private static final Set<String> TRUTH_TABLE_KEYS = Set.of("kind", "inputs", "outputs", "rows", "reference");
    private static final Set<String> VECTORS_KEYS = Set.of("kind", "steps", "reference");
    private static final Set<String> COMPARE_KEYS = Set.of("kind", "stimulus", "reference");
    private static final Set<String> STEP_KEYS = Set.of("set", "tick", "expect");
    private static final Set<String> REFERENCE_KEYS = Set.of("library", "module", "netlist");
    private static final Set<String> RANDOM_KEYS = Set.of("seed", "steps");
    private static final Set<String> HINT_KEYS = Set.of("kind", "code", "port", "text");

    private LessonReader() {
    }

    /** @throws LessonFormatException if the text is not a lesson document */
    public static Lesson read(String text) {
        JsonValue root;
        try {
            root = JsonParser.parse(text);
        } catch (JsonSyntaxException e) {
            throw new LessonFormatException("line " + e.line() + ", column " + e.column(), "the file is not valid"
                    + " JSON: " + e.detail() + ".");
        }
        return document(root);
    }

    /**
     * @throws LessonFormatException if the file is not a lesson document
     * @throws UncheckedIOException  if it cannot be read
     */
    public static Lesson read(Path file) {
        try {
            return read(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
    }

    // ---- document ---------------------------------------------------------------------------------------------

    private static Lesson document(JsonValue root) {
        JsonValue.Obj doc = object(root, "", "the document");
        JsonValue format = doc.get("format").orElseThrow(() -> new LessonFormatException("format", "the document"
                + " needs \"format\": \"" + Lesson.FORMAT + "\" (is this a lesson file?)."));
        if (!(format instanceof JsonValue.Str f) || !f.value().equals(Lesson.FORMAT)) {
            throw new LessonFormatException("format", "\"format\" must be \"" + Lesson.FORMAT + "\"; this file says "
                    + describe(format) + ".");
        }
        long version = integer(doc.get("version").orElseThrow(() -> new LessonFormatException("version",
                "the document needs a format version: \"version\": " + Lesson.VERSION + ".")), "version",
                "\"version\"", Long.MIN_VALUE, Long.MAX_VALUE);
        if (version != Lesson.VERSION) {
            throw new LessonFormatException("version", "this file uses lesson format version " + version
                    + ", but this program reads version " + Lesson.VERSION + ".");
        }
        checkKeys(doc, DOCUMENT_KEYS, "", "the document");
        JsonValue idValue = required(doc, "id", "", "the document");
        if (!(idValue instanceof JsonValue.Str id) || !ID.matcher(id.value()).matches()) {
            throw new LessonFormatException("id", "\"id\" must be lower-case letters, digits, - and _, starting with"
                    + " a letter or digit (such as \"ch1-not\"), not " + describe(idValue) + ".");
        }
        String title = text(required(doc, "title", "", "the document"), "title", "\"title\"");
        int chapter = (int) integer(required(doc, "chapter", "", "the document"), "chapter", "\"chapter\"", 1,
                Integer.MAX_VALUE);
        JsonValue.Obj meta = doc.get("meta").map(m -> object(m, "meta", "\"meta\"")).orElse(JsonValue.Obj.EMPTY);
        String goal = text(required(doc, "goal", "", "the document"), "goal", "\"goal\"");
        LessonInterface iface = lessonInterface(required(doc, "interface", "", "the document"));
        Optional<PartRules> parts = doc.get("parts").map(LessonReader::parts);
        Optional<Netlist> starter = doc.get("starter").map(s -> netlist(s, "starter"));
        Library library = doc.get("library").map(LessonReader::library).orElse(Library.EMPTY);
        Check check = check(required(doc, "check", "", "the document"));
        List<Hint> hints = new ArrayList<>();
        JsonValue.Arr hintArray = optionalArray(doc, "hints", "", "the document");
        for (int i = 0; i < hintArray.items().size(); i++) {
            hints.add(hint(hintArray.items().get(i), "hints[" + i + "]"));
        }
        List<String> unlocks = identifiers(optionalArray(doc, "unlocks", "", "the document"), "unlocks",
                "a module name in \"unlocks\"");
        return new Lesson(Lesson.VERSION, id.value(), title, chapter, meta, goal, iface, parts, starter, library,
                check, hints, unlocks);
    }

    private static LessonInterface lessonInterface(JsonValue v) {
        JsonValue.Obj o = object(v, "interface", "\"interface\"");
        checkKeys(o, INTERFACE_KEYS, "interface", "\"interface\"");
        String module = identifier(required(o, "module", "interface", "\"interface\""), "interface.module",
                "the interface's module name");
        Optional<String> clock = o.get("clock").map(c -> identifier(c, "interface.clock", "the clock"));
        JsonValue.Arr portArray = array(required(o, "ports", "interface", "\"interface\""), "interface.ports",
                "\"ports\"");
        List<Port> ports = new ArrayList<>();
        for (int i = 0; i < portArray.items().size(); i++) {
            ports.add(port(portArray.items().get(i), "interface.ports[" + i + "]"));
        }
        return new LessonInterface(module, ports, clock);
    }

    private static Port port(JsonValue v, String path) {
        JsonValue.Obj o = object(v, path, "a port");
        String name = identifier(required(o, "name", path, "a port"), path + ".name", "a port name");
        String what = "port \"" + name + "\"";
        checkKeys(o, PORT_KEYS, path, what);
        JsonValue dirValue = required(o, "dir", path, what);
        Optional<Direction> dir = dirValue instanceof JsonValue.Str s ? Direction.fromJson(s.value())
                .filter(d -> d != Direction.INOUT) : Optional.empty();
        if (dir.isEmpty()) {
            throw new LessonFormatException(path + ".dir", what + ": \"dir\" must be \"in\" or \"out\", not "
                    + describe(dirValue) + ".");
        }
        int width = o.get("width").map(w -> (int) integer(w, path + ".width", what + ": \"width\"", 1,
                Netlist.MAX_WIDTH)).orElse(1);
        return new Port(name, dir.get(), width);
    }

    private static PartRules parts(JsonValue v) {
        JsonValue.Obj o = object(v, "parts", "\"parts\"");
        checkKeys(o, PARTS_KEYS, "parts", "\"parts\"");
        List<PartRules.Limit> allow = new ArrayList<>();
        Optional<JsonValue> allowValue = o.get("allow");
        if (allowValue.isPresent()) {
            JsonValue.Arr a = nonEmpty(array(allowValue.get(), "parts.allow", "\"allow\""), "parts.allow",
                    "\"allow\"");
            for (int i = 0; i < a.items().size(); i++) {
                String path = "parts.allow[" + i + "]";
                JsonValue.Obj l = object(a.items().get(i), path, "an allowed part");
                checkKeys(l, LIMIT_KEYS, path, "an allowed part");
                String type = identifier(required(l, "type", path, "an allowed part"), path + ".type", "a part type");
                Optional<Integer> max = l.get("max").map(m -> (int) integer(m, path + ".max", "\"max\"", 0,
                        Integer.MAX_VALUE));
                allow.add(new PartRules.Limit(type, max));
            }
        }
        Optional<Integer> maxTotal = o.get("max_total").map(m -> (int) integer(m, "parts.max_total",
                "\"max_total\"", 1, Integer.MAX_VALUE));
        return new PartRules(allow, maxTotal);
    }

    private static Library library(JsonValue v) {
        JsonValue.Obj o = object(v, "library", "\"library\"");
        checkKeys(o, LIBRARY_KEYS, "library", "\"library\"");
        List<String> lessons = new ArrayList<>();
        JsonValue.Arr ids = optionalArray(o, "lessons", "library", "\"library\"");
        for (int i = 0; i < ids.items().size(); i++) {
            JsonValue id = ids.items().get(i);
            if (!(id instanceof JsonValue.Str s) || !ID.matcher(s.value()).matches()) {
                throw new LessonFormatException("library.lessons[" + i + "]", "a lesson id must be lower-case"
                        + " letters, digits, - and _ (such as \"ch2-half-adder\"), not " + describe(id) + ".");
            }
            lessons.add(s.value());
        }
        List<Module> modules = List.of();
        Optional<JsonValue> moduleArray = o.get("modules");
        if (moduleArray.isPresent()) {
            array(moduleArray.get(), "library.modules", "\"modules\"");
            JsonValue.Obj wrapper = JsonValue.Obj.EMPTY.with("format", new JsonValue.Str(Netlist.FORMAT))
                    .with("version", JsonValue.Num.of(Netlist.VERSION)).with("modules", moduleArray.get());
            modules = netlist(wrapper, "library").modules();
        }
        return new Library(lessons, modules);
    }

    /** an embedded netlist document; reader errors get {@code path} in front of their JSON path */
    private static Netlist netlist(JsonValue v, String path) {
        try {
            return NetlistReader.read(v);
        } catch (NetlistFormatException e) {
            String inner = e.diagnostic().location().element();
            throw new LessonFormatException(inner == null ? path : path + "." + inner, e.diagnostic().message());
        }
    }

    // ---- checks -----------------------------------------------------------------------------------------------

    private static Check check(JsonValue v) {
        JsonValue.Obj o = object(v, "check", "\"check\"");
        JsonValue kindValue = required(o, "kind", "check", "\"check\"");
        String kind = kindValue instanceof JsonValue.Str s ? s.value() : "";
        switch (kind) {
            case "truth_table" -> {
                checkKeys(o, TRUTH_TABLE_KEYS, "check", "a truth_table check");
                List<String> inputs = identifiers(optionalArray(o, "inputs", "check", "a truth_table check"),
                        "check.inputs", "an input column");
                List<String> outputs = identifiers(optionalArray(o, "outputs", "check", "a truth_table check"),
                        "check.outputs", "an output column");
                JsonValue rowsValue = required(o, "rows", "check", "a truth_table check");
                Optional<Reference> reference = o.get("reference").map(LessonReader::reference);
                if (rowsValue instanceof JsonValue.Str s && s.value().equals("exhaustive")) {
                    return new Check.TruthTable(inputs, outputs, List.of(), true, reference);
                }
                if (!(rowsValue instanceof JsonValue.Arr)) {
                    throw new LessonFormatException("check.rows", "\"rows\" must be a list of rows such as [\"0\","
                            + " \"1\"], or \"exhaustive\", not " + describe(rowsValue) + ".");
                }
                JsonValue.Arr rowArray = nonEmpty((JsonValue.Arr) rowsValue, "check.rows", "\"rows\"");
                List<List<Value>> rows = new ArrayList<>();
                for (int r = 0; r < rowArray.items().size(); r++) {
                    String path = "check.rows[" + r + "]";
                    JsonValue.Arr cells = nonEmpty(array(rowArray.items().get(r), path, "a row"), path, "a row");
                    List<Value> row = new ArrayList<>();
                    for (int c = 0; c < cells.items().size(); c++) {
                        row.add(value(cells.items().get(c), path + "[" + c + "]"));
                    }
                    rows.add(row);
                }
                return new Check.TruthTable(inputs, outputs, rows, false, reference);
            }
            case "vectors" -> {
                checkKeys(o, VECTORS_KEYS, "check", "a vectors check");
                JsonValue.Arr stepArray = nonEmpty(array(required(o, "steps", "check", "a vectors check"),
                        "check.steps", "\"steps\""), "check.steps", "\"steps\"");
                List<Check.Step> steps = new ArrayList<>();
                for (int i = 0; i < stepArray.items().size(); i++) {
                    steps.add(step(stepArray.items().get(i), "check.steps[" + i + "]"));
                }
                return new Check.Vectors(steps, o.get("reference").map(LessonReader::reference));
            }
            case "reference" -> {
                checkKeys(o, COMPARE_KEYS, "check", "a reference check");
                Reference reference = reference(required(o, "reference", "check", "a reference check"));
                return new Check.Compare(reference, stimulus(required(o, "stimulus", "check", "a reference check")));
            }
            default -> throw new LessonFormatException("check.kind", "\"kind\" must be \"truth_table\", \"vectors\""
                    + " or \"reference\", not " + describe(kindValue) + ".");
        }
    }

    private static Check.Step step(JsonValue v, String path) {
        JsonValue.Obj o = object(v, path, "a step");
        checkKeys(o, STEP_KEYS, path, "a step");
        boolean tick = false;
        Optional<JsonValue> tickValue = o.get("tick");
        if (tickValue.isPresent()) {
            if (!(tickValue.get() instanceof JsonValue.Bool b)) {
                throw new LessonFormatException(path + ".tick", "\"tick\" must be true or false, not "
                        + describe(tickValue.get()) + ".");
            }
            tick = b.value();
        }
        return new Check.Step(assignments(o, "set", path), tick, assignments(o, "expect", path));
    }

    private static List<Check.Assignment> assignments(JsonValue.Obj step, String key, String path) {
        List<Check.Assignment> out = new ArrayList<>();
        Optional<JsonValue> v = step.get(key);
        if (v.isEmpty()) {
            return out;
        }
        JsonValue.Obj o = object(v.get(), path + "." + key, "\"" + key + "\"");
        for (JsonValue.Member m : o.members()) {
            String p = path + "." + key + "." + m.key();
            identifier(new JsonValue.Str(m.key()), p, "a port name");
            out.add(new Check.Assignment(m.key(), value(m.value(), p)));
        }
        return out;
    }

    private static Check.Stimulus stimulus(JsonValue v) {
        if (v instanceof JsonValue.Str s && s.value().equals("exhaustive")) {
            return new Check.Exhaustive();
        }
        if (!(v instanceof JsonValue.Obj o)) {
            throw new LessonFormatException("check.stimulus", "\"stimulus\" must be \"exhaustive\" or {\"seed\": N,"
                    + " \"steps\": N} (seeded random inputs), not " + describe(v) + ".");
        }
        checkKeys(o, RANDOM_KEYS, "check.stimulus", "\"stimulus\"");
        long seed = integer(required(o, "seed", "check.stimulus", "a random stimulus"), "check.stimulus.seed",
                "\"seed\"", Long.MIN_VALUE, Long.MAX_VALUE);
        int steps = (int) integer(required(o, "steps", "check.stimulus", "a random stimulus"),
                "check.stimulus.steps", "\"steps\"", 1, MAX_RANDOM_STEPS);
        return new Check.Random(seed, steps);
    }

    private static Reference reference(JsonValue v) {
        String path = "check.reference";
        JsonValue.Obj o = object(v, path, "\"reference\"");
        checkKeys(o, REFERENCE_KEYS, path, "\"reference\"");
        Optional<String> module = o.get("module").map(m -> identifier(m, path + ".module", "the reference module"));
        Optional<JsonValue> library = o.get("library");
        Optional<JsonValue> netlist = o.get("netlist");
        if (library.isPresent() == netlist.isPresent()) {
            throw new LessonFormatException(path, "a reference needs either \"library\" (the id of a netlist library"
                    + " such as \"arith\") or \"netlist\" (a netlist document), not " + (library.isPresent()
                    ? "both." : "neither."));
        }
        if (library.isPresent()) {
            if (!(library.get() instanceof JsonValue.Str s) || !ID.matcher(s.value()).matches()) {
                throw new LessonFormatException(path + ".library", "a library id must be lower-case letters, digits,"
                        + " - and _ (such as \"arith\"), not " + describe(library.get()) + ".");
            }
            return new Reference.FromLibrary(s.value(), module);
        }
        return new Reference.Inline(netlist(netlist.get(), path + ".netlist"), module);
    }

    private static Hint hint(JsonValue v, String path) {
        JsonValue.Obj o = object(v, path, "a hint");
        checkKeys(o, HINT_KEYS, path, "a hint");
        Optional<FeedbackKind> kind = Optional.empty();
        Optional<JsonValue> kindValue = o.get("kind");
        if (kindValue.isPresent()) {
            kind = kindValue.get() instanceof JsonValue.Str s ? FeedbackKind.fromJson(s.value()) : Optional.empty();
            if (kind.isEmpty()) {
                throw new LessonFormatException(path + ".kind", "\"kind\" must be one of " + String.join(", ",
                        java.util.Arrays.stream(FeedbackKind.values()).map(FeedbackKind::json).toList()) + ", not "
                        + describe(kindValue.get()) + ".");
            }
        }
        Optional<String> code = Optional.empty();
        Optional<JsonValue> codeValue = o.get("code");
        if (codeValue.isPresent()) {
            if (!(codeValue.get() instanceof JsonValue.Str s) || !CODE.matcher(s.value()).matches()) {
                throw new LessonFormatException(path + ".code", "\"code\" must be a netlist diagnostic code such as"
                        + " \"NL030\", not " + describe(codeValue.get()) + ".");
            }
            code = Optional.of(s.value());
        }
        Optional<String> port = o.get("port").map(p -> identifier(p, path + ".port", "\"port\""));
        String text = text(required(o, "text", path, "a hint"), path + ".text", "\"text\"");
        if (kind.isEmpty() && code.isEmpty() && port.isEmpty()) {
            throw new LessonFormatException(path, "a hint needs at least one of \"kind\", \"code\" and \"port\" to say"
                    + " when it applies.");
        }
        return new Hint(kind, code, port, text);
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    private static Value value(JsonValue v, String path) {
        if (!(v instanceof JsonValue.Str s)) {
            throw new LessonFormatException(path, "a value must be a string such as \"1\" or \"0b0101\", not "
                    + describe(v) + ".");
        }
        try {
            return Value.parse(s.value());
        } catch (IllegalArgumentException e) {
            throw new LessonFormatException(path, e.getMessage() + ".");
        }
    }

    private static List<String> identifiers(JsonValue.Arr a, String path, String what) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.items().size(); i++) {
            out.add(identifier(a.items().get(i), path + "[" + i + "]", what));
        }
        return out;
    }

    private static long integer(JsonValue v, String path, String what, long min, long max) {
        Optional<Long> n = v instanceof JsonValue.Num num ? num.asLong() : Optional.empty();
        if (n.isEmpty() || n.get() < min || n.get() > max) {
            String range = min == Long.MIN_VALUE ? "a whole number" : max == Integer.MAX_VALUE
                    ? "a whole number from " + min : "a whole number from " + min + " to " + max;
            throw new LessonFormatException(path, what + " must be " + range + ", not " + describe(v) + ".");
        }
        return n.get();
    }

    private static String text(JsonValue v, String path, String what) {
        if (v instanceof JsonValue.Str s && !s.value().isBlank()) {
            return s.value();
        }
        throw new LessonFormatException(path, what + " must be a non-empty string, not " + describe(v) + ".");
    }

    private static JsonValue required(JsonValue.Obj o, String key, String path, String what) {
        return o.get(key).orElseThrow(() -> new LessonFormatException(join(path, key), what + " needs \"" + key
                + "\"."));
    }

    private static JsonValue.Arr optionalArray(JsonValue.Obj o, String key, String path, String what) {
        Optional<JsonValue> v = o.get(key);
        return v.isEmpty() ? new JsonValue.Arr(List.of()) : array(v.get(), join(path, key), "\"" + key + "\" of "
                + what);
    }

    private static JsonValue.Arr nonEmpty(JsonValue.Arr a, String path, String what) {
        if (a.items().isEmpty()) {
            throw new LessonFormatException(path, what + " must not be empty.");
        }
        return a;
    }

    private static JsonValue.Obj object(JsonValue v, String path, String what) {
        if (v instanceof JsonValue.Obj o) {
            return o;
        }
        throw new LessonFormatException(path, what + " must be a JSON object { ... }, not " + describe(v) + ".");
    }

    private static JsonValue.Arr array(JsonValue v, String path, String what) {
        if (v instanceof JsonValue.Arr a) {
            return a;
        }
        throw new LessonFormatException(path, what + " must be a JSON array [ ... ], not " + describe(v) + ".");
    }

    private static String identifier(JsonValue v, String path, String what) {
        if (v instanceof JsonValue.Str s && Names.isIdentifier(s.value())) {
            return s.value();
        }
        throw new LessonFormatException(path, what + " must be a name made of letters, digits and _ that does not"
                + " start with a digit (such as \"sum\"), not " + describe(v) + ".");
    }

    private static void checkKeys(JsonValue.Obj o, Set<String> allowed, String path, String what) {
        for (String key : o.keys()) {
            if (!allowed.contains(key)) {
                String hint = Names.closest(key, allowed).map(s -> " Did you mean \"" + s + "\"?").orElse(
                        " Allowed: " + String.join(", ", allowed.stream().sorted().toList()) + ".");
                throw new LessonFormatException(join(path, key), what + " has an unknown member \"" + key + "\"."
                        + hint);
            }
        }
    }

    private static String describe(JsonValue v) {
        return switch (v) {
            case JsonValue.Str s -> "\"" + s.value() + "\"";
            case JsonValue.Num n -> n.text();
            case JsonValue.Bool b -> String.valueOf(b.value());
            default -> "a " + v.typeName();
        };
    }

    private static String join(String path, String key) {
        return path.isEmpty() ? key : path + "." + key;
    }
}
