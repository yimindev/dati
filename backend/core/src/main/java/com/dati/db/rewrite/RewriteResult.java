package com.dati.db.rewrite;

/** Outcome of a row filter rewrite; {@code applied=false} means the input SQL is returned unchanged. */
public record RewriteResult(String sql, boolean applied) {
}
