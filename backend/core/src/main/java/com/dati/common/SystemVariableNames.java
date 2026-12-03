package com.dati.common;

import java.time.format.DateTimeFormatter;
import java.util.Set;

/** Names and formatting shared by row policies and parameterized SQL templates. */
public final class SystemVariableNames {

    public static final Set<String> USER = Set.of(
            "_user.id", "_user.name", "_user.display_name");

    public static final Set<String> ALL = Set.of(
            "_user.id", "_user.name", "_user.display_name", "_now", "_date");

    public static final DateTimeFormatter NOW_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private SystemVariableNames() {
    }
}
