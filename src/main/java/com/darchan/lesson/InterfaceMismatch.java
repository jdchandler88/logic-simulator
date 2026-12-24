package com.darchan.lesson;

import com.darchan.netlist.Module;
import com.darchan.netlist.Port;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * One way a module's ports differ from a lesson's interface.
 *
 * @param problem  what differs
 * @param port     the port's name
 * @param expected the port the interface asks for (empty for an extra port)
 * @param actual   the module's port (empty for a missing port)
 */
public record InterfaceMismatch(Problem problem, String port, Optional<Port> expected, Optional<Port> actual) {

    /** kinds of difference */
    public enum Problem { MISSING, EXTRA, DIRECTION, WIDTH }

    /** the differences between {@code module}'s ports and {@code iface}'s, interface order first, then extra ports */
    public static List<InterfaceMismatch> compare(LessonInterface iface, Module module) {
        List<InterfaceMismatch> out = new ArrayList<>();
        for (Port want : iface.ports()) {
            Optional<Port> have = module.port(want.name());
            if (have.isEmpty()) {
                out.add(new InterfaceMismatch(Problem.MISSING, want.name(), Optional.of(want), have));
            } else if (have.get().direction() != want.direction()) {
                out.add(new InterfaceMismatch(Problem.DIRECTION, want.name(), Optional.of(want), have));
            } else if (have.get().width() != want.width()) {
                out.add(new InterfaceMismatch(Problem.WIDTH, want.name(), Optional.of(want), have));
            }
        }
        for (Port have : module.ports()) {
            if (iface.port(have.name()).isEmpty()) {
                out.add(new InterfaceMismatch(Problem.EXTRA, have.name(), Optional.empty(), Optional.of(have)));
            }
        }
        return out;
    }

    /** a short description for lesson authors */
    @Override
    public String toString() {
        return switch (problem) {
            case MISSING -> "no port " + port;
            case EXTRA -> "extra port " + port;
            case DIRECTION -> "port " + port + " is " + actual.orElseThrow().direction() + ", not "
                    + expected.orElseThrow().direction();
            case WIDTH -> "port " + port + " is " + actual.orElseThrow().width() + " bits wide, not "
                    + expected.orElseThrow().width();
        };
    }
}
