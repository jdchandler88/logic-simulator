package com.darchan.lesson;

import java.util.Arrays;
import java.util.stream.Collectors;

/** Small lesson and netlist documents for tests, written as JSON text. */
public final class TestLessons {

    private TestLessons() {
    }

    /** interface {@code m}: input a, output y */
    public static final String IFACE = "\"interface\": {\"module\": \"m\", \"ports\": [{\"name\": \"a\", \"dir\": \"in\"},"
            + " {\"name\": \"y\", \"dir\": \"out\"}]}";

    /** the two-row NOT truth table */
    public static final String NOT_ROWS = "\"check\": {\"kind\": \"truth_table\", \"rows\": [[\"0\", \"1\"], [\"1\", \"0\"]]}";

    /** a lesson document with the usual header and these members */
    public static String lesson(String... members) {
        return "{\"format\": \"darchan-lesson\", \"version\": 1, \"id\": \"t\", \"title\": \"T\", \"chapter\": 1,"
                + " \"goal\": \"g\", " + String.join(", ", members) + "}";
    }

    public static Lesson read(String... members) {
        return LessonReader.read(lesson(members));
    }

    /** a netlist document with these modules */
    public static String netlist(String... modules) {
        return "{\"format\": \"darchan-netlist\", \"version\": 1, \"modules\": [" + String.join(", ", modules) + "]}";
    }

    /**
     * A module.
     *
     * @param ports     comma-separated {@code name:dir} or {@code name:dir:width}
     * @param instances instance objects as JSON
     */
    public static String module(String name, String ports, String... instances) {
        String p = Arrays.stream(ports.split(",")).filter(s -> !s.isBlank()).map(s -> {
            String[] f = s.trim().split(":");
            return "{\"name\": \"" + f[0] + "\", \"dir\": \"" + f[1] + "\"" + (f.length > 2 ? ", \"width\": " + f[2]
                    : "") + "}";
        }).collect(Collectors.joining(", "));
        return "{\"name\": \"" + name + "\", \"ports\": [" + p + "], \"instances\": [" + String.join(", ", instances)
                + "]}";
    }

    /** an instance with pins {@code pin=net,...} */
    public static String inst(String name, String type, String pins) {
        String p = Arrays.stream(pins.split(",")).map(s -> {
            String[] f = s.trim().split("=");
            return "\"" + f[0] + "\": \"" + f[1] + "\"";
        }).collect(Collectors.joining(", "));
        return "{\"name\": \"" + name + "\", \"type\": \"" + type + "\", \"pins\": {" + p + "}}";
    }

    /** module {@code name} (a → y) made of one NOT gate */
    public static String notModule(String name) {
        return module(name, "a:in,y:out", inst("g", "NOT", "in=a,out=y"));
    }

    /** an inline reference to {@code netlist} */
    public static String inlineRef(String netlist) {
        return "\"reference\": {\"netlist\": " + netlist + "}";
    }
}
