package com.darchan.lesson;

import com.darchan.netlist.Netlist;

import java.util.Objects;
import java.util.Optional;

/**
 * A trusted implementation of the lesson's circuit, as a netlist: written into the lesson, or taken from a netlist
 * library by id. Lessons contain no Java components.
 */
public sealed interface Reference permits Reference.Inline, Reference.FromLibrary {

    /** the module of the reference that implements the lesson's interface, if not the interface's module name */
    Optional<String> module();

    /** the module to use: {@link #module()}, or the interface's module name */
    default String moduleOr(String interfaceModule) {
        return module().orElse(interfaceModule);
    }

    /** a netlist document in the lesson */
    record Inline(Netlist netlist, Optional<String> module) implements Reference {
        public Inline {
            Objects.requireNonNull(netlist, "netlist");
            Objects.requireNonNull(module, "module");
        }
    }

    /** a netlist library document, by id ({@code arith} is {@code netlist/lib/arith.json} in this repository) */
    record FromLibrary(String library, Optional<String> module) implements Reference {
        public FromLibrary {
            Objects.requireNonNull(library, "library");
            Objects.requireNonNull(module, "module");
        }
    }
}
