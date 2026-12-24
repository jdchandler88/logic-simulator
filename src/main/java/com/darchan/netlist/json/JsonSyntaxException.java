package com.darchan.netlist.json;

/** Malformed JSON text, with the 1-based line and column where reading stopped. */
public final class JsonSyntaxException extends RuntimeException {

    private final int line;
    private final int column;
    private final String detail;

    public JsonSyntaxException(String detail, int line, int column) {
        super("line " + line + ", column " + column + ": " + detail);
        this.line = line;
        this.column = column;
        this.detail = detail;
    }

    public int line() {
        return line;
    }

    public int column() {
        return column;
    }

    /** what is wrong, without the position */
    public String detail() {
        return detail;
    }
}
