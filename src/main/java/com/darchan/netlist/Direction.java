package com.darchan.netlist;

import java.util.Optional;

/** Direction of a module port or primitive pin, as seen from inside the module. */
public enum Direction {

    /** driven from outside, read inside */
    IN("in"),
    /** driven inside, read outside */
    OUT("out"),
    /** a shared (tri-state) connection: may be driven from both sides */
    INOUT("inout");

    private final String json;

    Direction(String json) {
        this.json = json;
    }

    /** the spelling in a netlist file: {@code in}, {@code out} or {@code inout} */
    public String json() {
        return json;
    }

    public static Optional<Direction> fromJson(String text) {
        for (Direction d : values()) {
            if (d.json.equals(text)) {
                return Optional.of(d);
            }
        }
        return Optional.empty();
    }

    @Override
    public String toString() {
        return json;
    }
}
