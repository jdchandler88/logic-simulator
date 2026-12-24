package com.darchan.lesson;

import com.darchan.netlist.Direction;
import com.darchan.netlist.Port;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What the learner's circuit must look like from outside: the name of its top module and its ports.
 *
 * @param module the module name the learner's top module must have
 * @param ports  the ports it must have, exactly (name, direction, width), in the order the lesson shows them
 * @param clock  the port that is the lesson's clock, if it has one: a 1-bit {@code in} port, driven by the checker
 */
public record LessonInterface(String module, List<Port> ports, Optional<String> clock) {

    public LessonInterface {
        Objects.requireNonNull(module, "module");
        ports = List.copyOf(ports);
        Objects.requireNonNull(clock, "clock");
    }

    public Optional<Port> port(String name) {
        return ports.stream().filter(p -> p.name().equals(name)).findFirst();
    }

    /** the {@code in} ports other than the clock, in order: what a check drives */
    public List<Port> inputs() {
        return ports.stream().filter(p -> p.direction() == Direction.IN && !clock.equals(Optional.of(p.name())))
                .toList();
    }

    /** the {@code out} ports, in order: what a check compares */
    public List<Port> outputs() {
        return ports.stream().filter(p -> p.direction() == Direction.OUT).toList();
    }
}
