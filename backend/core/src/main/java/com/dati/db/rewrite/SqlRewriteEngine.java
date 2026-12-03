package com.dati.db.rewrite;

import java.util.Map;
import java.util.Set;

/**
 * SQL-level row filter injection. Implementations must never expose their parser
 * types through this interface, so the engine can be replaced without touching callers.
 */
public interface SqlRewriteEngine {

    /**
     * Wraps every protected table reference into a filtered derived table.
     * Returns the original string untouched when no protected table is referenced.
     *
     * @param sql              SQL with optional {@code ?} placeholders
     * @param defaultSchema    schema used for unqualified table references; may be null
     * @param filtersByTable   policy predicate SQL keyed by resolved table
     * @throws RowRewriteException when the query cannot be rewritten safely
     */
    RewriteResult rewrite(String sql, String defaultSchema, Map<TableKey, String> filtersByTable);

    /**
     * Re-parses the rewritten SQL and verifies that its bind placeholders still match
     * the executed statement's bindings.
     *
     * @param defaultSchema schema used to resolve unqualified table references
     * @throws RowRewriteException when the output is unparseable or the placeholder count changed
     */
    void assertRewritten(String rewrittenSql, String defaultSchema,
                         Set<TableKey> protectedTables, int bindingCount);
}
