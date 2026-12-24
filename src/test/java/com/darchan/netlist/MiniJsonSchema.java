package com.darchan.netlist;

import com.darchan.netlist.json.JsonValue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Just enough of JSON Schema (draft 2020-12) to check documents against {@code docs/schema/netlist.schema.json} in
 * tests without a dependency: {@code type}, {@code const}, {@code enum}, {@code required}, {@code properties},
 * {@code additionalProperties}, {@code propertyNames}, {@code items}, {@code minItems}, {@code pattern},
 * {@code minimum}, {@code maximum}, {@code oneOf}, {@code anyOf}, local {@code $ref}s and references to other schema
 * files given to the constructor ({@code netlist.schema.json}, {@code netlist.schema.json#/$defs/module}).
 * Annotations ({@code title}, {@code description} ...) are ignored; any other keyword fails loudly so the schema
 * cannot silently use something this checker skips.
 */
public final class MiniJsonSchema {

    private static final List<String> ANNOTATIONS = List.of("$schema", "$id", "title", "description", "$defs");

    private final JsonValue.Obj root;
    private final Map<String, JsonValue> external;

    public MiniJsonSchema(JsonValue root) {
        this(root, Map.of());
    }

    /** @param external other schema documents by the file name that {@code $ref}s use */
    public MiniJsonSchema(JsonValue root, Map<String, JsonValue> external) {
        this.root = (JsonValue.Obj) root;
        this.external = Map.copyOf(external);
    }

    /** the problems found, empty if {@code doc} is valid */
    public List<String> validate(JsonValue doc) {
        List<String> errors = new ArrayList<>();
        check(root, root, doc, "$", errors);
        return errors;
    }

    /** @param base the schema document that local references in {@code schema} point into */
    private void check(JsonValue.Obj base, JsonValue.Obj schema, JsonValue v, String path, List<String> errors) {
        for (JsonValue.Member m : schema.members()) {
            JsonValue k = m.value();
            switch (m.key()) {
                case "$ref" -> {
                    String ref = ((JsonValue.Str) k).value();
                    JsonValue.Obj target = base;
                    if (!ref.startsWith("#")) {
                        int hash = ref.indexOf('#');
                        String file = hash < 0 ? ref : ref.substring(0, hash);
                        if (!external.containsKey(file)) {
                            throw new IllegalStateException("unknown schema file in $ref: " + ref);
                        }
                        target = (JsonValue.Obj) external.get(file);
                        ref = hash < 0 ? "" : ref.substring(hash);
                    }
                    check(target, ref.isEmpty() ? target : resolve(target, ref), v, path, errors);
                }
                case "oneOf", "anyOf" -> {
                    int matching = 0;
                    for (JsonValue alternative : ((JsonValue.Arr) k).items()) {
                        List<String> inner = new ArrayList<>();
                        check(base, (JsonValue.Obj) alternative, v, path, inner);
                        matching += inner.isEmpty() ? 1 : 0;
                    }
                    if (m.key().equals("oneOf") ? matching != 1 : matching == 0) {
                        errors.add(path + ": " + matching + " alternatives of " + m.key() + " match");
                    }
                }
                case "minItems" -> {
                    if (v instanceof JsonValue.Arr a && a.items().size() < number((JsonValue.Num) k).intValue()) {
                        errors.add(path + ": fewer than " + k + " items");
                    }
                }
                case "type" -> {
                    List<String> types = k instanceof JsonValue.Arr a
                            ? a.items().stream().map(t -> ((JsonValue.Str) t).value()).toList()
                            : List.of(((JsonValue.Str) k).value());
                    if (types.stream().noneMatch(t -> hasType(v, t))) {
                        errors.add(path + ": expected " + types + " but got " + v.typeName());
                    }
                }
                case "const" -> {
                    if (!jsonEquals(k, v)) {
                        errors.add(path + ": expected const " + k);
                    }
                }
                case "enum" -> {
                    if (((JsonValue.Arr) k).items().stream().noneMatch(e -> jsonEquals(e, v))) {
                        errors.add(path + ": not in enum " + k);
                    }
                }
                case "required" -> {
                    if (v instanceof JsonValue.Obj o) {
                        for (JsonValue r : ((JsonValue.Arr) k).items()) {
                            if (o.get(((JsonValue.Str) r).value()).isEmpty()) {
                                errors.add(path + ": missing " + r);
                            }
                        }
                    }
                }
                case "properties" -> {
                    if (v instanceof JsonValue.Obj o) {
                        for (JsonValue.Member p : ((JsonValue.Obj) k).members()) {
                            Optional<JsonValue> child = o.get(p.key());
                            child.ifPresent(c -> check(base, (JsonValue.Obj) p.value(), c, path + "." + p.key(), errors));
                        }
                    }
                }
                case "additionalProperties" -> {
                    if (v instanceof JsonValue.Obj o) {
                        JsonValue.Obj props = schema.get("properties").map(p -> (JsonValue.Obj) p)
                                .orElse(JsonValue.Obj.EMPTY);
                        for (JsonValue.Member member : o.members()) {
                            if (props.get(member.key()).isPresent()) {
                                continue;
                            }
                            if (k instanceof JsonValue.Bool b) {
                                if (!b.value()) {
                                    errors.add(path + ": unexpected member " + member.key());
                                }
                            } else {
                                check(base, (JsonValue.Obj) k, member.value(), path + "." + member.key(), errors);
                            }
                        }
                    }
                }
                case "propertyNames" -> {
                    if (v instanceof JsonValue.Obj o) {
                        for (String key : o.keys()) {
                            check(base, (JsonValue.Obj) k, new JsonValue.Str(key), path + "{" + key + "}", errors);
                        }
                    }
                }
                case "items" -> {
                    if (v instanceof JsonValue.Arr a) {
                        for (int i = 0; i < a.items().size(); i++) {
                            check(base, (JsonValue.Obj) k, a.items().get(i), path + "[" + i + "]", errors);
                        }
                    }
                }
                case "pattern" -> {
                    if (v instanceof JsonValue.Str s
                            && !Pattern.compile(((JsonValue.Str) k).value()).matcher(s.value()).find()) {
                        errors.add(path + ": \"" + s.value() + "\" does not match the pattern");
                    }
                }
                case "minimum" -> {
                    if (v instanceof JsonValue.Num n && number(n).compareTo(number((JsonValue.Num) k)) < 0) {
                        errors.add(path + ": below minimum " + k);
                    }
                }
                case "maximum" -> {
                    if (v instanceof JsonValue.Num n && number(n).compareTo(number((JsonValue.Num) k)) > 0) {
                        errors.add(path + ": above maximum " + k);
                    }
                }
                default -> {
                    if (!ANNOTATIONS.contains(m.key())) {
                        throw new IllegalStateException("MiniJsonSchema does not support keyword " + m.key());
                    }
                }
            }
        }
    }

    private static JsonValue.Obj resolve(JsonValue.Obj base, String ref) {
        if (!ref.startsWith("#/$defs/")) {
            throw new IllegalStateException("only $defs references are supported: " + ref);
        }
        JsonValue.Obj defs = (JsonValue.Obj) base.get("$defs").orElseThrow();
        return (JsonValue.Obj) defs.get(ref.substring("#/$defs/".length())).orElseThrow(
                () -> new IllegalStateException("no definition " + ref));
    }

    private static boolean hasType(JsonValue v, String type) {
        return switch (type) {
            case "object" -> v instanceof JsonValue.Obj;
            case "array" -> v instanceof JsonValue.Arr;
            case "string" -> v instanceof JsonValue.Str;
            case "number" -> v instanceof JsonValue.Num;
            case "integer" -> v instanceof JsonValue.Num n && number(n).stripTrailingZeros().scale() <= 0;
            case "boolean" -> v instanceof JsonValue.Bool;
            case "null" -> v instanceof JsonValue.Null;
            default -> throw new IllegalStateException("unknown type " + type);
        };
    }

    private static boolean jsonEquals(JsonValue a, JsonValue b) {
        if (a instanceof JsonValue.Num x && b instanceof JsonValue.Num y) {
            return number(x).compareTo(number(y)) == 0;
        }
        return a.equals(b);
    }

    private static BigDecimal number(JsonValue.Num n) {
        return new BigDecimal(n.text());
    }
}
