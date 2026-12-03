package com.dati.db.rewrite;

/**
 * Counts {@code ?} placeholders outside string literals, quoted identifiers and comments.
 * Backslash escapes are recognized inside single- and double-quoted text.
 */
public final class SqlPlaceholderCounter {

    private SqlPlaceholderCounter() {
    }

    public static int count(String sql) {
        if (sql == null) {
            return 0;
        }
        int count = 0;
        int index = 0;
        while (index < sql.length()) {
            char current = sql.charAt(index);
            if (current == '\'' || current == '"' || current == '`') {
                index = skipQuoted(sql, index, current);
                continue;
            }
            if (current == '-' && index + 1 < sql.length() && sql.charAt(index + 1) == '-') {
                index = skipLineComment(sql, index);
                continue;
            }
            if (current == '/' && index + 1 < sql.length() && sql.charAt(index + 1) == '*') {
                index = skipBlockComment(sql, index);
                continue;
            }
            if (current == '?') {
                count++;
            }
            index++;
        }
        return count;
    }

    private static int skipQuoted(String sql, int start, char quote) {
        int index = start + 1;
        while (index < sql.length()) {
            char current = sql.charAt(index);
            if (current == '\\' && quote != '`') {
                index += 2;
                continue;
            }
            if (current == quote) {
                if (index + 1 < sql.length() && sql.charAt(index + 1) == quote) {
                    index += 2;
                    continue;
                }
                return index + 1;
            }
            index++;
        }
        return index;
    }

    private static int skipLineComment(String sql, int start) {
        int index = start + 2;
        while (index < sql.length() && sql.charAt(index) != '\n') {
            index++;
        }
        return index;
    }

    private static int skipBlockComment(String sql, int start) {
        int index = start + 2;
        while (index + 1 < sql.length()
                && !(sql.charAt(index) == '*' && sql.charAt(index + 1) == '/')) {
            index++;
        }
        return Math.min(index + 2, sql.length());
    }
}
