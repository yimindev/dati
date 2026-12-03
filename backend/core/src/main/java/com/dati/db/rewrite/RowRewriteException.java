package com.dati.db.rewrite;

import lombok.Getter;

/** Signals that a query cannot be filtered safely; callers must deny execution. */
@Getter
public class RowRewriteException extends RuntimeException {

    public enum Reason {
        /** The SQL or the policy predicate could not be parsed. */
        PARSE_ERROR,
        /** The statement uses a construct that cannot be rewritten. */
        UNSUPPORTED_NODE,
        /** A table reference has no schema and the data source has no default schema. */
        SCHEMA_UNRESOLVED,
        /** A column is qualified with schema and table, which a derived table alias cannot preserve. */
        AMBIGUOUS_REF,
        /** The rewritten SQL changed the number of bind placeholders. */
        BINDING_MISMATCH,
        /** A protected table reference survived the rewrite. */
        RESIDUAL_PROTECTED_TABLE
    }

    private final Reason reason;

    public RowRewriteException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public RowRewriteException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }
}
