package com.darchan.netlist;

import com.darchan.netlist.json.JsonValue;

import java.util.Objects;

/**
 * A module port: a net of the module that is also a pin of every instance of the module.
 *
 * @param name      identifier, unique among the module's ports, nets and instances
 * @param direction {@code in}, {@code out} or {@code inout}
 * @param width     bits, 1..{@value Netlist#MAX_WIDTH}
 * @param meta      free-form data for tools (layout, labels); ignored by simulators, kept on round trip
 */
public record Port(String name, Direction direction, int width, JsonValue.Obj meta) {

    public Port {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(direction, "direction");
        meta = meta == null ? JsonValue.Obj.EMPTY : meta;
    }

    public Port(String name, Direction direction, int width) {
        this(name, direction, width, JsonValue.Obj.EMPTY);
    }
}
