package com.darchan.netlist;

import com.darchan.netlist.json.JsonValue;

import java.util.Objects;

/**
 * An internal net (wire or bus) of a module.
 *
 * @param name  identifier, unique among the module's ports, nets and instances
 * @param width bits, 1..{@value Netlist#MAX_WIDTH}
 * @param meta  free-form data for tools; ignored by simulators, kept on round trip
 */
public record Net(String name, int width, JsonValue.Obj meta) {

    public Net {
        Objects.requireNonNull(name, "name");
        meta = meta == null ? JsonValue.Obj.EMPTY : meta;
    }

    public Net(String name, int width) {
        this(name, width, JsonValue.Obj.EMPTY);
    }
}
