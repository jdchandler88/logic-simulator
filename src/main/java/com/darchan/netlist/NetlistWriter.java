package com.darchan.netlist;

import com.darchan.netlist.json.JsonValue;
import com.darchan.netlist.json.JsonWriter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Writes the {@link Netlist} model as a netlist document in the canonical layout of {@code docs/NETLIST_FORMAT.md}:
 * fixed member order, two-space indentation, one line per port, net and instance, defaults ({@code width} 1, empty
 * lists, empty {@code meta}) left out, connections in canonical spelling. The output depends only on the model, so
 * writing is deterministic and {@code read(write(n)).equals(n)} for every netlist the reader can produce, meta
 * included (meta members keep their order and numbers their exact text).
 */
public final class NetlistWriter {

    private NetlistWriter() {
    }

    public static String write(Netlist netlist) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"format\": ").append(JsonWriter.quote(Netlist.FORMAT)).append(",\n");
        sb.append("  \"version\": ").append(netlist.version()).append(",\n");
        netlist.top().ifPresent(t -> sb.append("  \"top\": ").append(JsonWriter.quote(t)).append(",\n"));
        if (!netlist.meta().isEmpty()) {
            sb.append("  \"meta\": ").append(JsonWriter.compact(netlist.meta())).append(",\n");
        }
        sb.append("  \"modules\": [");
        List<Module> modules = netlist.modules();
        for (int i = 0; i < modules.size(); i++) {
            sb.append(i == 0 ? "\n" : ",\n");
            module(modules.get(i), sb);
        }
        sb.append(modules.isEmpty() ? "]\n" : "\n  ]\n");
        sb.append("}\n");
        return sb.toString();
    }

    /**
     * The document as {@link #write(Netlist)} lays it out, for embedding in a larger document: every line after the
     * first is prefixed with {@code indent}, and there is no final newline.
     */
    public static String write(Netlist netlist, String indent) {
        return indent(write(netlist).stripTrailing(), indent);
    }

    /**
     * One module in the canonical layout, as it appears in the {@code modules} array of a document but starting at
     * {@code indent} (each nesting level adds two spaces); no final newline.
     */
    public static String writeModule(Module module, String indent) {
        StringBuilder sb = new StringBuilder();
        module(module, sb);
        return indent(sb.toString().substring(4).replace("\n    ", "\n"), indent);
    }

    private static String indent(String text, String indent) {
        return text.replace("\n", "\n" + indent);
    }

    public static void write(Netlist netlist, Path file) {
        try {
            Files.writeString(file, write(netlist), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }

    private static void module(Module m, StringBuilder sb) {
        sb.append("    {\n");
        sb.append("      \"name\": ").append(JsonWriter.quote(m.name()));
        if (!m.meta().isEmpty()) {
            sb.append(",\n      \"meta\": ").append(JsonWriter.compact(m.meta()));
        }
        list(sb, "ports", m.ports().stream().map(NetlistWriter::port).toList());
        list(sb, "nets", m.nets().stream().map(NetlistWriter::net).toList());
        list(sb, "instances", m.instances().stream().map(NetlistWriter::instance).toList());
        sb.append("\n    }");
    }

    private static void list(StringBuilder sb, String key, List<JsonValue> items) {
        if (items.isEmpty()) {
            return;
        }
        sb.append(",\n      ").append(JsonWriter.quote(key)).append(": [");
        for (int i = 0; i < items.size(); i++) {
            sb.append(i == 0 ? "\n" : ",\n").append("        ");
            JsonWriter.compact(items.get(i), sb);
        }
        sb.append("\n      ]");
    }

    private static JsonValue port(Port p) {
        JsonValue.Obj o = JsonValue.Obj.EMPTY.with("name", new JsonValue.Str(p.name()))
                .with("dir", new JsonValue.Str(p.direction().json()));
        if (p.width() != 1) {
            o = o.with("width", JsonValue.Num.of(p.width()));
        }
        return withMeta(o, p.meta());
    }

    private static JsonValue net(Net n) {
        JsonValue.Obj o = JsonValue.Obj.EMPTY.with("name", new JsonValue.Str(n.name()));
        if (n.width() != 1) {
            o = o.with("width", JsonValue.Num.of(n.width()));
        }
        return withMeta(o, n.meta());
    }

    private static JsonValue instance(Instance i) {
        JsonValue.Obj o = JsonValue.Obj.EMPTY.with("name", new JsonValue.Str(i.name()))
                .with("type", new JsonValue.Str(i.type()));
        if (!i.params().isEmpty()) {
            JsonValue.Obj params = JsonValue.Obj.EMPTY;
            for (Param p : i.params()) {
                params = params.with(p.name(), p.value());
            }
            o = o.with("params", params);
        }
        if (!i.connections().isEmpty()) {
            JsonValue.Obj pins = JsonValue.Obj.EMPTY;
            for (Connection c : i.connections()) {
                pins = pins.with(c.pin(), new JsonValue.Str(c.signal().toString()));
            }
            o = o.with("pins", pins);
        }
        return withMeta(o, i.meta());
    }

    private static JsonValue.Obj withMeta(JsonValue.Obj o, JsonValue.Obj meta) {
        return meta.isEmpty() ? o : o.with("meta", meta);
    }
}
