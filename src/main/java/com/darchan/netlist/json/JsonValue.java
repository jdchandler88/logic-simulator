package com.darchan.netlist.json;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * An immutable JSON value. Object members keep their order and numbers keep their exact text, so a document read with
 * {@link JsonParser} and written with {@link JsonWriter} comes back unchanged (apart from whitespace). That is what
 * lets a netlist's free-form {@code meta} survive a round trip untouched.
 */
public sealed interface JsonValue permits JsonValue.Obj, JsonValue.Arr, JsonValue.Str, JsonValue.Num,
        JsonValue.Bool, JsonValue.Null {

    /** the JSON type name used in messages: object, array, string, number, boolean or null */
    String typeName();

    /** One member of an object. */
    record Member(String key, JsonValue value) {
        public Member {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(value, "value");
        }
    }

    /** An object; members in document order, keys unique. */
    record Obj(List<Member> members) implements JsonValue {

        public static final Obj EMPTY = new Obj(List.of());

        public Obj {
            members = List.copyOf(members);
            for (int i = 0; i < members.size(); i++) {
                for (int j = 0; j < i; j++) {
                    if (members.get(j).key().equals(members.get(i).key())) {
                        throw new IllegalArgumentException("duplicate key " + members.get(i).key());
                    }
                }
            }
        }

        public Optional<JsonValue> get(String key) {
            for (Member m : members) {
                if (m.key().equals(key)) {
                    return Optional.of(m.value());
                }
            }
            return Optional.empty();
        }

        public List<String> keys() {
            List<String> keys = new ArrayList<>(members.size());
            for (Member m : members) {
                keys.add(m.key());
            }
            return keys;
        }

        public boolean isEmpty() {
            return members.isEmpty();
        }

        /** a copy with {@code key} set to {@code value} (replaced in place if present, else appended) */
        public Obj with(String key, JsonValue value) {
            List<Member> out = new ArrayList<>(members);
            for (int i = 0; i < out.size(); i++) {
                if (out.get(i).key().equals(key)) {
                    out.set(i, new Member(key, value));
                    return new Obj(out);
                }
            }
            out.add(new Member(key, value));
            return new Obj(out);
        }

        @Override
        public String typeName() {
            return "object";
        }
    }

    /** An array. */
    record Arr(List<JsonValue> items) implements JsonValue {
        public Arr {
            items = List.copyOf(items);
        }

        @Override
        public String typeName() {
            return "array";
        }
    }

    /** A string. */
    record Str(String value) implements JsonValue {
        public Str {
            Objects.requireNonNull(value, "value");
        }

        @Override
        public String typeName() {
            return "string";
        }
    }

    /**
     * A number, kept as its JSON text ({@code 12}, {@code -0.5}, {@code 1e3}) so it is written back exactly as read.
     */
    record Num(String text) implements JsonValue {

        private static final BigDecimal LONG_LIMIT = BigDecimal.valueOf(Long.MAX_VALUE);

        private static final Pattern NUMBER = Pattern.compile("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?");

        public Num {
            Objects.requireNonNull(text, "text");
            if (!NUMBER.matcher(text).matches()) {
                throw new IllegalArgumentException("not a JSON number: " + text);
            }
        }

        public static Num of(long value) {
            return new Num(Long.toString(value));
        }

        /**
         * The value if it is a whole number that fits a {@code long}. As in JSON Schema, a number with a zero fraction
         * or a positive exponent ({@code 8.0}, {@code 1e3}) counts as whole.
         */
        public Optional<Long> asLong() {
            try {
                BigDecimal v = new BigDecimal(text);
                if (v.signum() == 0) {
                    return Optional.of(0L);
                }
                if (v.stripTrailingZeros().scale() > 0 || v.abs().compareTo(LONG_LIMIT) > 0) {
                    return Optional.empty();
                }
                return Optional.of(v.longValueExact());
            } catch (ArithmeticException | NumberFormatException e) {
                return Optional.empty();
            }
        }

        @Override
        public String typeName() {
            return "number";
        }
    }

    /** {@code true} or {@code false}. */
    record Bool(boolean value) implements JsonValue {
        @Override
        public String typeName() {
            return "boolean";
        }
    }

    /** {@code null}. */
    record Null() implements JsonValue {

        public static final Null INSTANCE = new Null();

        @Override
        public String typeName() {
            return "null";
        }
    }
}
