package com.darchan.netlist;

import com.darchan.netlist.json.JsonValue;

import java.util.Objects;

/**
 * A parameter of a primitive instance, such as {@code width}. Values are JSON integers or strings.
 */
public record Param(String name, JsonValue value) {

    public Param {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        if (!(value instanceof JsonValue.Num) && !(value instanceof JsonValue.Str)) {
            throw new IllegalArgumentException("parameter " + name + " must be a number or a string, not a "
                    + value.typeName());
        }
    }

    public static Param of(String name, long value) {
        return new Param(name, JsonValue.Num.of(value));
    }

    public static Param of(String name, String value) {
        return new Param(name, new JsonValue.Str(value));
    }
}
