package com.darchan.netlist;

/**
 * Where a {@link Diagnostic} points: a module, optionally one of its ports, nets or instances, optionally a pin of
 * that instance, optionally a bit range. Rendered as {@code module/element.pin[msb:lsb]}, e.g.
 * {@code adder8/fa3.cin[0]}, {@code adder8/carry[3:1]} or {@code adder8}. A problem found while reading the file,
 * before there is a module to point at, has no module and the JSON path in {@code element}
 * (e.g. {@code modules[0].ports[2].dir}).
 *
 * @param module  module name, or null for the document
 * @param element port, net or instance name (or JSON path for a document location), or null
 * @param pin     pin of the instance, or null
 * @param msb     most significant bit of the range, or -1 for none
 * @param lsb     least significant bit of the range, or -1 for none
 */
public record Location(String module, String element, String pin, int msb, int lsb) {

    public static Location document() {
        return new Location(null, null, null, -1, -1);
    }

    /** a place in the file that has no module yet (a JSON path) */
    public static Location json(String path) {
        return new Location(null, path, null, -1, -1);
    }

    public static Location module(String module) {
        return new Location(module, null, null, -1, -1);
    }

    public static Location element(String module, String element) {
        return new Location(module, element, null, -1, -1);
    }

    public static Location pin(String module, String instance, String pin) {
        return new Location(module, instance, pin, -1, -1);
    }

    /** this location narrowed to bits {@code msb..lsb} */
    public Location bits(int msbBit, int lsbBit) {
        return new Location(module, element, pin, msbBit, lsbBit);
    }

    /** this location narrowed to one bit */
    public Location bit(int bit) {
        return bits(bit, bit);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        if (module != null) {
            sb.append(module);
        }
        if (element != null) {
            if (module != null) {
                sb.append('/');
            }
            sb.append(element);
        }
        if (pin != null) {
            sb.append('.').append(pin);
        }
        if (msb >= 0) {
            sb.append('[').append(msb);
            if (lsb != msb) {
                sb.append(':').append(lsb);
            }
            sb.append(']');
        }
        return sb.isEmpty() ? "(document)" : sb.toString();
    }
}
