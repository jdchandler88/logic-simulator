package com.darchan.lesson;

/**
 * The text is not a lesson document this reader accepts: malformed JSON, a structure that does not match the format
 * (a missing or unknown member, a wrong type, a malformed value), or an unsupported format version.
 */
public final class LessonFormatException extends IllegalArgumentException {

    private final String path;
    private final String detail;

    /**
     * @param path   where: a JSON path such as {@code check.rows[2][1]}, or a line and column for malformed JSON;
     *               empty for the whole document
     * @param detail what is wrong
     */
    public LessonFormatException(String path, String detail) {
        super((path.isEmpty() ? "(document)" : path) + ": " + detail);
        this.path = path;
        this.detail = detail;
    }

    public String path() {
        return path;
    }

    public String detail() {
        return detail;
    }
}
