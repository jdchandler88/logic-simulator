package com.darchan.netlist;

import com.darchan.netlist.json.JsonValue;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A part placed in a module: a primitive ({@link Primitive}) or another module.
 *
 * @param name        identifier, unique among the module's ports, nets and instances
 * @param type        a primitive name ({@code AND}, {@code DFF} ...) or the name of a module in the netlist
 * @param params      primitive parameters such as {@code width}, in document order
 * @param connections pins and what they connect to, in document order; a pin left out is unconnected
 * @param meta        free-form data for tools; ignored by simulators, kept on round trip
 */
public record Instance(String name, String type, List<Param> params, List<Connection> connections,
                       JsonValue.Obj meta) {

    public Instance {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        params = List.copyOf(params);
        connections = List.copyOf(connections);
        meta = meta == null ? JsonValue.Obj.EMPTY : meta;
    }

    public Instance(String name, String type, List<Param> params, List<Connection> connections) {
        this(name, type, params, connections, JsonValue.Obj.EMPTY);
    }

    public Optional<Param> param(String paramName) {
        return params.stream().filter(p -> p.name().equals(paramName)).findFirst();
    }

    public Optional<Connection> connection(String pin) {
        return connections.stream().filter(c -> c.pin().equals(pin)).findFirst();
    }

    /** the primitive this instance places, if its type is one */
    public Optional<Primitive> primitive() {
        return Primitive.byName(type);
    }
}
