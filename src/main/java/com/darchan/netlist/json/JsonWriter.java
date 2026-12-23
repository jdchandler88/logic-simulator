package com.darchan.netlist.json;

/**
 * Writes {@link JsonValue}s as text. Output is deterministic: members in their stored order, numbers as their stored
 * text, strings with the minimal escapes ({@code \" \\ \n \r \t}, other control characters as {@code \}{@code u00XX});
 * everything else, including non-ASCII characters, is written as is.
 */
public final class JsonWriter {

    private JsonWriter() {
    }

    /** one line: {@code {"a": 1, "b": [true, null]}} */
    public static String compact(JsonValue value) {
        StringBuilder sb = new StringBuilder();
        compact(value, sb);
        return sb.toString();
    }

    public static void compact(JsonValue value, StringBuilder sb) {
        switch (value) {
            case JsonValue.Obj o -> {
                sb.append('{');
                for (int i = 0; i < o.members().size(); i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    JsonValue.Member m = o.members().get(i);
                    quote(m.key(), sb);
                    sb.append(": ");
                    compact(m.value(), sb);
                }
                sb.append('}');
            }
            case JsonValue.Arr a -> {
                sb.append('[');
                for (int i = 0; i < a.items().size(); i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    compact(a.items().get(i), sb);
                }
                sb.append(']');
            }
            case JsonValue.Str s -> quote(s.value(), sb);
            case JsonValue.Num n -> sb.append(n.text());
            case JsonValue.Bool b -> sb.append(b.value());
            case JsonValue.Null ignored -> sb.append("null");
        }
    }

    /** {@code s} as a JSON string literal */
    public static String quote(String s) {
        StringBuilder sb = new StringBuilder();
        quote(s, sb);
        return sb.toString();
    }

    public static void quote(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }
}
