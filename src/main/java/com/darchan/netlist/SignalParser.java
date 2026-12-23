package com.darchan.netlist;

import java.util.ArrayList;
import java.util.List;

/** Recursive-descent parser for {@link Signal#parse}. */
final class SignalParser {

    /** bit indexes have at most this many digits (far wider than any net, small enough never to overflow) */
    private static final int MAX_INDEX_DIGITS = 7;

    private final String text;
    private int pos;

    SignalParser(String text) {
        this.text = text;
    }

    Signal parse() {
        skipSpaces();
        if (pos >= text.length()) {
            throw error("the connection is empty: write a net name such as \"a\", a slice such as \"a[3:0]\" or a"
                    + " constant such as \"0\"");
        }
        Signal result;
        if (text.charAt(pos) == '{') {
            pos++;
            List<Signal> parts = new ArrayList<>();
            while (true) {
                skipSpaces();
                parts.add(part());
                skipSpaces();
                if (pos >= text.length()) {
                    throw error("missing '}' at the end of the concatenation");
                }
                char c = text.charAt(pos++);
                if (c == '}') {
                    break;
                }
                if (c != ',') {
                    pos--;
                    throw error("expected ',' or '}' in the concatenation");
                }
            }
            result = parts.size() == 1 ? parts.get(0) : new Signal.Concat(parts);
        } else {
            result = part();
        }
        skipSpaces();
        if (pos < text.length()) {
            throw error("unexpected '" + text.charAt(pos) + "'");
        }
        return result;
    }

    private Signal part() {
        if (pos >= text.length()) {
            throw error("expected a net name or a constant");
        }
        char c = text.charAt(pos);
        if (c >= '0' && c <= '9') {
            return literal();
        }
        if (c == '{') {
            throw error("concatenations cannot be nested: list all parts in one {...}");
        }
        if (!isIdentifierChar(c)) {
            throw error("expected a net name or a constant, found '" + c + "'");
        }
        int start = pos;
        while (pos < text.length() && isIdentifierChar(text.charAt(pos))) {
            pos++;
        }
        String name = text.substring(start, pos);
        skipSpaces();
        if (pos >= text.length() || text.charAt(pos) != '[') {
            return Signal.Ref.whole(name);
        }
        pos++;
        skipSpaces();
        int msb = index();
        skipSpaces();
        int lsb = msb;
        if (pos < text.length() && text.charAt(pos) == ':') {
            pos++;
            skipSpaces();
            lsb = index();
            skipSpaces();
        }
        if (pos >= text.length() || text.charAt(pos) != ']') {
            throw error("expected ']' after the bit index");
        }
        pos++;
        if (msb < lsb) {
            throw error("write slices most significant bit first: " + name + "[" + lsb + ":" + msb + "], not "
                    + name + "[" + msb + ":" + lsb + "]");
        }
        return new Signal.Ref(name, msb, lsb);
    }

    private Signal literal() {
        int start = pos;
        if (text.startsWith("0b", pos)) {
            pos += 2;
            if (pos >= text.length() || (text.charAt(pos) != '0' && text.charAt(pos) != '1')) {
                pos = start;
                throw error("a binary constant needs digits after 0b, e.g. 0b0101");
            }
            StringBuilder digits = new StringBuilder();
            while (pos < text.length() && (text.charAt(pos) == '0' || text.charAt(pos) == '1'
                    || text.charAt(pos) == '_')) {
                if (text.charAt(pos) != '_') {
                    digits.append(text.charAt(pos));
                }
                pos++;
            }
            if (pos < text.length() && isIdentifierChar(text.charAt(pos))) {
                throw error("only the digits 0 and 1 may follow 0b");
            }
            return new Signal.Literal(digits.toString());
        }
        char c = text.charAt(pos++);
        if ((c == '0' || c == '1') && (pos >= text.length() || !isIdentifierChar(text.charAt(pos)))) {
            return new Signal.Literal(String.valueOf(c));
        }
        pos = start;
        throw error("a constant is 0, 1 or binary digits after 0b (e.g. 0b1010); names cannot start with a digit");
    }

    private int index() {
        int start = pos;
        while (pos < text.length() && text.charAt(pos) >= '0' && text.charAt(pos) <= '9') {
            pos++;
        }
        if (start == pos) {
            throw error("expected a bit number");
        }
        if (pos - start > MAX_INDEX_DIGITS) {
            pos = start;
            throw error("bit number too large");
        }
        return Integer.parseInt(text.substring(start, pos));
    }

    private static boolean isIdentifierChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }

    private void skipSpaces() {
        while (pos < text.length() && text.charAt(pos) == ' ') {
            pos++;
        }
    }

    private Signal.SignalSyntaxException error(String detail) {
        return new Signal.SignalSyntaxException(text, pos + 1, detail);
    }
}
