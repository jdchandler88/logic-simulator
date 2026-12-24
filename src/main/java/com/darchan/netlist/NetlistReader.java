package com.darchan.netlist;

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

/**
 * Reads netlist documents ({@code docs/NETLIST_FORMAT.md}) into the {@link Netlist} model.
 *
 * <p>The reader checks exactly what the JSON Schema ({@code docs/schema/netlist.schema.json}) checks, plus that
 * slices are written most significant bit first: well-formed JSON ({@link DiagnosticCode#NL001}), the document
 * structure, member types, identifier syntax, widths 1..64 and connection syntax ({@link DiagnosticCode#NL002}),
 * and the format name and version ({@link DiagnosticCode#NL003}). It stops at the first such problem and throws
 * {@link NetlistFormatException}. Everything else (unknown types, width mismatches, several drivers ...) is left to
 * {@code com.darchan.netlist.validate.NetlistValidator}, which reports all problems at once. Unknown members are
 * rejected, except anywhere inside {@code meta}, which is kept as is.
 */
public final class NetlistReader {

    private static final Set<String> DOCUMENT_KEYS = Set.of("format", "version", "top", "modules", "meta");
    private static final Set<String> MODULE_KEYS = Set.of("name", "ports", "nets", "instances", "meta");
    private static final Set<String> PORT_KEYS = Set.of("name", "dir", "width", "meta");
    private static final Set<String> NET_KEYS = Set.of("name", "width", "meta");
    private static final Set<String> INSTANCE_KEYS = Set.of("name", "type", "params", "pins", "meta");

    private NetlistReader() {
    }

    /** @throws NetlistFormatException if the text is not a netlist document */
    public static Netlist read(String text) {
        JsonValue root;
        try {
            root = JsonParser.parse(text);
        } catch (JsonSyntaxException e) {
            throw new NetlistFormatException(DiagnosticCode.NL001, Location.json("line " + e.line() + ", column "
                    + e.column()), "the file is not valid JSON: " + e.detail() + ".");
        }
        return document(root);
    }

    /**
     * Reads a netlist document that is already parsed, e.g. one embedded in a larger JSON document such as a lesson.
     * JSON paths in errors are relative to {@code root}.
     *
     * @throws NetlistFormatException if the value is not a netlist document
     */
    public static Netlist read(JsonValue root) {
        return document(root);
    }

    /**
     * @throws NetlistFormatException if the file is not a netlist document
     * @throws UncheckedIOException   if it cannot be read
     */
    public static Netlist read(Path file) {
        try {
            return read(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
    }

    // ---- document structure ---------------------------------------------------------------------------------

    private static Netlist document(JsonValue root) {
        JsonValue.Obj doc = object(root, "", "the document");
        Optional<JsonValue> format = doc.get("format");
        if (format.isEmpty()) {
            throw structure("format", "the document needs \"format\": \"" + Netlist.FORMAT + "\" (is this a netlist"
                    + " file?).");
        }
        if (!(format.get() instanceof JsonValue.Str f) || !f.value().equals(Netlist.FORMAT)) {
            throw new NetlistFormatException(DiagnosticCode.NL003, Location.json("format"), "\"format\" must be \""
                    + Netlist.FORMAT + "\"; this file says " + describe(format.get()) + ".");
        }
        JsonValue versionValue = doc.get("version").orElseThrow(() -> structure("version",
                "the document needs a format version: \"version\": " + Netlist.VERSION + "."));
        Optional<Long> version = versionValue instanceof JsonValue.Num n ? n.asLong() : Optional.empty();
        if (version.isEmpty()) {
            throw structure("version", "\"version\" must be a whole number, not " + describe(versionValue) + ".");
        }
        if (version.get() != Netlist.VERSION) {
            throw new NetlistFormatException(DiagnosticCode.NL003, Location.json("version"), "this file uses netlist"
                    + " format version " + version.get() + ", but this program reads version " + Netlist.VERSION
                    + ".");
        }
        checkKeys(doc, DOCUMENT_KEYS, "", "the document");
        Optional<String> top = doc.get("top").map(t -> identifier(t, "top", "\"top\""));
        JsonValue.Arr modulesArray = array(doc.get("modules").orElseThrow(() -> structure("modules",
                "the document needs \"modules\": [ ... ] (a list of module definitions).")), "modules", "\"modules\"");
        List<Module> modules = new ArrayList<>();
        for (int i = 0; i < modulesArray.items().size(); i++) {
            modules.add(module(modulesArray.items().get(i), "modules[" + i + "]"));
        }
        return new Netlist(Netlist.VERSION, modules, top, meta(doc, "", "the document"));
    }

    private static Module module(JsonValue v, String path) {
        JsonValue.Obj o = object(v, path, "a module");
        String name = identifier(required(o, "name", path, "a module"), path + ".name", "a module's name");
        String what = "module \"" + name + "\"";
        checkKeys(o, MODULE_KEYS, path, what);
        List<Port> ports = new ArrayList<>();
        JsonValue.Arr portArray = optionalArray(o, "ports", path, what);
        for (int i = 0; i < portArray.items().size(); i++) {
            ports.add(port(portArray.items().get(i), path + ".ports[" + i + "]", what));
        }
        List<Net> nets = new ArrayList<>();
        JsonValue.Arr netArray = optionalArray(o, "nets", path, what);
        for (int i = 0; i < netArray.items().size(); i++) {
            nets.add(net(netArray.items().get(i), path + ".nets[" + i + "]", what));
        }
        List<Instance> instances = new ArrayList<>();
        JsonValue.Arr instanceArray = optionalArray(o, "instances", path, what);
        for (int i = 0; i < instanceArray.items().size(); i++) {
            instances.add(instance(instanceArray.items().get(i), path + ".instances[" + i + "]", what));
        }
        return new Module(name, ports, nets, instances, meta(o, path, what));
    }

    private static Port port(JsonValue v, String path, String module) {
        JsonValue.Obj o = object(v, path, "a port of " + module);
        String name = identifier(required(o, "name", path, "a port of " + module), path + ".name",
                "a port name in " + module);
        String what = "port \"" + name + "\" of " + module;
        checkKeys(o, PORT_KEYS, path, what);
        JsonValue dirValue = required(o, "dir", path, what);
        Optional<Direction> dir = dirValue instanceof JsonValue.Str s ? Direction.fromJson(s.value())
                : Optional.empty();
        if (dir.isEmpty()) {
            throw structure(path + ".dir", what + ": \"dir\" must be \"in\", \"out\" or \"inout\", not "
                    + describe(dirValue) + ".");
        }
        return new Port(name, dir.get(), width(o, path, what), meta(o, path, what));
    }

    private static Net net(JsonValue v, String path, String module) {
        JsonValue.Obj o = object(v, path, "a net of " + module);
        String name = identifier(required(o, "name", path, "a net of " + module), path + ".name",
                "a net name in " + module);
        String what = "net \"" + name + "\" of " + module;
        checkKeys(o, NET_KEYS, path, what);
        return new Net(name, width(o, path, what), meta(o, path, what));
    }

    private static Instance instance(JsonValue v, String path, String module) {
        JsonValue.Obj o = object(v, path, "an instance in " + module);
        String name = identifier(required(o, "name", path, "an instance in " + module), path + ".name",
                "an instance name in " + module);
        String what = "instance \"" + name + "\" in " + module;
        checkKeys(o, INSTANCE_KEYS, path, what);
        String type = identifier(required(o, "type", path, what), path + ".type", "the type of " + what);
        List<Param> params = new ArrayList<>();
        for (JsonValue.Member m : optionalObject(o, "params", path, what).members()) {
            String p = path + ".params." + m.key();
            identifier(new JsonValue.Str(m.key()), p, "a parameter name of " + what);
            if (!(m.value() instanceof JsonValue.Num) && !(m.value() instanceof JsonValue.Str)) {
                throw structure(p, what + ": parameter \"" + m.key() + "\" must be a number or a string, not "
                        + describe(m.value()) + ".");
            }
            params.add(new Param(m.key(), m.value()));
        }
        List<Connection> connections = new ArrayList<>();
        for (JsonValue.Member m : optionalObject(o, "pins", path, what).members()) {
            String p = path + ".pins." + m.key();
            identifier(new JsonValue.Str(m.key()), p, "a pin name of " + what);
            if (!(m.value() instanceof JsonValue.Str s)) {
                throw structure(p, what + ": pin \"" + m.key() + "\" must be connected with a string such as \"a\","
                        + " \"a[3:0]\", \"{a, b}\" or \"0\", not " + describe(m.value()) + ".");
            }
            try {
                connections.add(new Connection(m.key(), Signal.parse(s.value())));
            } catch (Signal.SignalSyntaxException e) {
                throw structure(p, what + ", pin \"" + m.key() + "\": cannot read \"" + s.value() + "\" (at"
                        + " character " + e.column() + "): " + e.getMessage() + ".");
            }
        }
        return new Instance(name, type, params, connections, meta(o, path, what));
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private static int width(JsonValue.Obj o, String path, String what) {
        Optional<JsonValue> w = o.get("width");
        if (w.isEmpty()) {
            return 1;
        }
        Optional<Long> n = w.get() instanceof JsonValue.Num num ? num.asLong() : Optional.empty();
        if (n.isEmpty() || n.get() < 1 || n.get() > Netlist.MAX_WIDTH) {
            throw structure(path + ".width", what + ": \"width\" must be a whole number from 1 to "
                    + Netlist.MAX_WIDTH + ", not " + describe(w.get()) + ".");
        }
        return n.get().intValue();
    }

    private static JsonValue.Obj meta(JsonValue.Obj o, String path, String what) {
        Optional<JsonValue> m = o.get("meta");
        if (m.isEmpty()) {
            return JsonValue.Obj.EMPTY;
        }
        return object(m.get(), join(path, "meta"), "\"meta\" of " + what);
    }

    private static JsonValue required(JsonValue.Obj o, String key, String path, String what) {
        return o.get(key).orElseThrow(() -> structure(join(path, key), what + " needs \"" + key + "\"."));
    }

    private static JsonValue.Arr optionalArray(JsonValue.Obj o, String key, String path, String what) {
        Optional<JsonValue> v = o.get(key);
        return v.isEmpty() ? new JsonValue.Arr(List.of()) : array(v.get(), join(path, key), "\"" + key
                + "\" of " + what);
    }

    private static JsonValue.Obj optionalObject(JsonValue.Obj o, String key, String path, String what) {
        Optional<JsonValue> v = o.get(key);
        return v.isEmpty() ? JsonValue.Obj.EMPTY : object(v.get(), join(path, key), "\"" + key + "\" of " + what);
    }

    private static JsonValue.Obj object(JsonValue v, String path, String what) {
        if (v instanceof JsonValue.Obj o) {
            return o;
        }
        throw structure(path, what + " must be a JSON object { ... }, not " + describe(v) + ".");
    }

    private static JsonValue.Arr array(JsonValue v, String path, String what) {
        if (v instanceof JsonValue.Arr a) {
            return a;
        }
        throw structure(path, what + " must be a JSON array [ ... ], not " + describe(v) + ".");
    }

    private static String identifier(JsonValue v, String path, String what) {
        if (v instanceof JsonValue.Str s && Names.isIdentifier(s.value())) {
            return s.value();
        }
        throw structure(path, what + " must be a name made of letters, digits and _ that does not start with a"
                + " digit (such as \"sum\" or \"fa_3\"), not " + describe(v) + ".");
    }

    private static void checkKeys(JsonValue.Obj o, Set<String> allowed, String path, String what) {
        for (String key : o.keys()) {
            if (!allowed.contains(key)) {
                String hint = Names.closest(key, allowed).map(s -> " Did you mean \"" + s + "\"?").orElse(
                        " Allowed: " + String.join(", ", allowed.stream().sorted().toList())
                                + " (put anything else in \"meta\").");
                throw structure(join(path, key), what + " has an unknown member \"" + key + "\"." + hint);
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

    private static NetlistFormatException structure(String path, String message) {
        return new NetlistFormatException(DiagnosticCode.NL002, path.isEmpty() ? Location.document()
                : Location.json(path), message);
    }
}
