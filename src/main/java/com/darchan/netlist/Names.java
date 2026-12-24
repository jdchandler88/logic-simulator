package com.darchan.netlist;

import java.util.Collection;
import java.util.Optional;
import java.util.regex.Pattern;

/** Identifier rules shared by the reader, the validator and the elaborator. */
public final class Names {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private Names() {
    }

    /** letters, digits and {@code _}, not starting with a digit */
    public static boolean isIdentifier(String s) {
        return s != null && IDENTIFIER.matcher(s).matches();
    }

    /**
     * {@code X} and {@code Z} name the unknown and floating levels and the snapshot fields that hold them, so they may
     * not name a port, net or instance.
     */
    public static boolean isReserved(String s) {
        return "X".equals(s) || "Z".equals(s);
    }

    /**
     * The candidate closest to {@code name} if it is close enough to be a likely typo (case-insensitive edit distance
     * of at most a third of the length, at least 1), for "did you mean" hints.
     */
    public static Optional<String> closest(String name, Collection<String> candidates) {
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        String lower = name.toLowerCase();
        for (String c : candidates) {
            int d = distance(lower, c.toLowerCase());
            if (d < bestDistance) {
                bestDistance = d;
                best = c;
            }
        }
        int limit = Math.max(1, name.length() / 3);
        return best != null && bestDistance <= limit ? Optional.of(best) : Optional.empty();
    }

    /** edit distance (optimal string alignment) */
    static int distance(String a, String b) {
        // optimal string alignment: insertions, deletions, substitutions and swaps of neighbours cost 1
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) {
            d[i][0] = i;
        }
        for (int j = 0; j <= b.length(); j++) {
            d[0][j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
                }
            }
        }
        return d[a.length()][b.length()];
    }
}
