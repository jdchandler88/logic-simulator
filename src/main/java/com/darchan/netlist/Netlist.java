package com.darchan.netlist;

import com.darchan.netlist.json.JsonValue;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A netlist document: a library of module definitions and, optionally, which of them is the top (the circuit to
 * simulate). The file format is specified in {@code docs/NETLIST_FORMAT.md}; {@link NetlistReader} and
 * {@link NetlistWriter} convert between files and this model. The model is plain immutable data: it may hold
 * mistakes (an unknown type, a width mismatch) so that a validator can report them; see
 * {@code com.darchan.netlist.validate.NetlistValidator}.
 *
 * @param version format version, {@value #VERSION}
 * @param modules module definitions, in document order
 * @param top     the top module's name, if the document names one
 * @param meta    free-form data for tools; ignored by simulators, kept on round trip
 */
public record Netlist(int version, List<Module> modules, Optional<String> top, JsonValue.Obj meta) {

    /** value of the {@code format} member of every netlist document */
    public static final String FORMAT = "darchan-netlist";

    /** the format version this implementation reads and writes */
    public static final int VERSION = 1;

    /** widest port or net (and widest primitive) */
    public static final int MAX_WIDTH = 64;

    public Netlist {
        modules = List.copyOf(modules);
        Objects.requireNonNull(top, "top");
        meta = meta == null ? JsonValue.Obj.EMPTY : meta;
    }

    public Netlist(List<Module> modules, String top) {
        this(VERSION, modules, Optional.ofNullable(top), JsonValue.Obj.EMPTY);
    }

    /** the first module called {@code name} */
    public Optional<Module> module(String name) {
        return modules.stream().filter(m -> m.name().equals(name)).findFirst();
    }

    /** this document with {@code top} as its top module (null for none) */
    public Netlist withTop(String newTop) {
        return new Netlist(version, modules, Optional.ofNullable(newTop), meta);
    }

    /**
     * This document plus the modules of {@code library} that it does not define itself, so a circuit can use parts
     * from a separate library document (as a lesson would use the parts a learner has unlocked). A module defined in
     * both must be identical (meta included); this document's top and meta are kept.
     *
     * @throws IllegalArgumentException if a module is defined differently in the two documents
     */
    public Netlist withLibrary(Netlist library) {
        List<Module> merged = new ArrayList<>(modules);
        for (Module m : library.modules()) {
            Optional<Module> mine = module(m.name());
            if (mine.isEmpty()) {
                merged.add(m);
            } else if (!mine.get().equals(m)) {
                throw new IllegalArgumentException("module " + m.name() + " is defined differently in the library;"
                        + " rename one of them");
            }
        }
        return new Netlist(version, merged, top, meta);
    }
}
