package com.dati.db.rewrite.jsqlparser;

import com.dati.db.rewrite.RewriteResult;
import com.dati.db.rewrite.RowRewriteException;
import com.dati.db.rewrite.SqlPlaceholderCounter;
import com.dati.db.rewrite.TableKey;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("JSqlParser row filter rewriting")
class JsqlParserRewriteEngineTest {

    private static final String SCHEMA = "sales";
    private static final TableKey ORDERS = new TableKey(SCHEMA, "orders");

    private final JsqlParserRewriteEngine engine = new JsqlParserRewriteEngine();

    private static Map<TableKey, String> ordersFilter(String predicate) {
        return Map.of(ORDERS, predicate);
    }

    private static int occurrences(String text, String fragment) {
        return text.split(java.util.regex.Pattern.quote(fragment), -1).length - 1;
    }

    private static void assertParses(String sql) {
        assertThatCode(() -> CCJSqlParserUtil.parse(sql)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("wraps a single table and keeps the alias")
    void wrapsSingleTable() {
        RewriteResult result = engine.rewrite(
                "SELECT o.id FROM sales.orders o WHERE o.status = 'paid'",
                SCHEMA, ordersFilter("tenant_id = 'acme'"));

        assertThat(result.applied()).isTrue();
        assertThat(result.sql())
                .contains("FROM (SELECT * FROM sales.orders WHERE tenant_id = 'acme') o")
                .contains("WHERE o.status = 'paid'");
        assertParses(result.sql());
    }

    @Test
    @DisplayName("uses the table name as alias when the query has none")
    void usesTableNameWhenNoAlias() {
        RewriteResult result = engine.rewrite(
                "SELECT * FROM sales.orders", SCHEMA, ordersFilter("tenant_id = 'acme'"));

        assertThat(result.applied()).isTrue();
        assertThat(result.sql())
                .isEqualTo("SELECT * FROM (SELECT * FROM sales.orders WHERE tenant_id = 'acme') orders");
    }

    @Test
    @DisplayName("wraps both sides of a self join independently")
    void wrapsSelfJoin() {
        RewriteResult result = engine.rewrite(
                "SELECT * FROM sales.orders o1 JOIN sales.orders o2 ON o2.parent_id = o1.id",
                SCHEMA, ordersFilter("tenant_id = 'acme'"));

        assertThat(result.applied()).isTrue();
        assertThat(occurrences(result.sql(), "SELECT * FROM sales.orders WHERE tenant_id = 'acme'"))
                .isEqualTo(2);
        assertParses(result.sql());
    }

    @Test
    @DisplayName("wraps a joined protected table only")
    void wrapsJoinedTable() {
        RewriteResult result = engine.rewrite(
                "SELECT * FROM sales.customers c LEFT JOIN sales.orders o ON o.customer_id = c.id",
                SCHEMA, ordersFilter("tenant_id = 'acme'"));

        assertThat(result.applied()).isTrue();
        assertThat(result.sql()).contains("LEFT JOIN (SELECT * FROM sales.orders WHERE");
        assertThat(result.sql()).contains("sales.customers c");
        assertParses(result.sql());
    }

    @Test
    @DisplayName("wraps subqueries in WHERE")
    void wrapsSubqueryInWhere() {
        RewriteResult result = engine.rewrite(
                "SELECT * FROM sales.customers c WHERE c.id IN (SELECT o.customer_id FROM sales.orders o)",
                SCHEMA, ordersFilter("tenant_id = 'acme'"));

        assertThat(result.applied()).isTrue();
        assertThat(result.sql()).contains("(SELECT * FROM sales.orders WHERE tenant_id = 'acme') o");
        assertParses(result.sql());
    }

    @Test
    @DisplayName("wraps derived tables in FROM")
    void wrapsDerivedTable() {
        RewriteResult result = engine.rewrite(
                "SELECT * FROM (SELECT * FROM sales.orders) x", SCHEMA, ordersFilter("t = 1"));

        assertThat(result.applied()).isTrue();
        assertThat(result.sql()).contains("(SELECT * FROM sales.orders WHERE t = 1) orders");
        assertParses(result.sql());
    }

    @Test
    @DisplayName("wraps CTE bodies")
    void wrapsCte() {
        RewriteResult result = engine.rewrite(
                "WITH x AS (SELECT * FROM sales.orders) SELECT * FROM x",
                SCHEMA, ordersFilter("t = 1"));

        assertThat(result.applied()).isTrue();
        assertThat(result.sql()).contains("(SELECT * FROM sales.orders WHERE t = 1) orders");
        assertParses(result.sql());
    }

    @Test
    @DisplayName("wraps every UNION branch")
    void wrapsUnionBranches() {
        RewriteResult result = engine.rewrite(
                "SELECT id FROM sales.orders UNION ALL SELECT id FROM sales.orders",
                SCHEMA, ordersFilter("t = 1"));

        assertThat(result.applied()).isTrue();
        assertThat(occurrences(result.sql(), "SELECT * FROM sales.orders WHERE t = 1"))
                .isEqualTo(2);
        assertParses(result.sql());
    }

    @Test
    @DisplayName("keeps bind placeholders in place")
    void keepsPlaceholders() {
        String sql = "SELECT * FROM sales.orders o WHERE o.x = ? AND o.y = ?";
        RewriteResult result = engine.rewrite(sql, SCHEMA, ordersFilter("t = 1"));

        assertThat(result.applied()).isTrue();
        assertThat(SqlPlaceholderCounter.count(result.sql())).isEqualTo(2);
        assertParses(result.sql().replace("?", "1"));
    }

    @Test
    @DisplayName("matching is case insensitive")
    void matchingIsCaseInsensitive() {
        RewriteResult result = engine.rewrite(
                "SELECT * FROM sales.ORDERS", SCHEMA,
                Map.of(new TableKey("SALES", "ORDERS"), "t = 1"));

        assertThat(result.applied()).isTrue();
    }

    @Test
    @DisplayName("unprotected queries are returned byte for byte")
    void unprotectedQueryPassesThrough() {
        String sql = "SELECT * FROM sales.customers WHERE id = 1";
        RewriteResult result = engine.rewrite(sql, SCHEMA, ordersFilter("t = 1"));

        assertThat(result.applied()).isFalse();
        assertThat(result.sql()).isEqualTo(sql);
    }

    @Test
    @DisplayName("an empty filter map skips parsing entirely")
    void emptyFiltersSkipParsing() {
        RewriteResult result = engine.rewrite("not sql at all", SCHEMA, Map.of());

        assertThat(result.applied()).isFalse();
        assertThat(result.sql()).isEqualTo("not sql at all");
    }

    @Test
    @DisplayName("rejects non-SELECT statements while filtering")
    void rejectsNonSelect() {
        assertThatThrownBy(() -> engine.rewrite(
                "UPDATE sales.orders SET status = 'x'", SCHEMA, ordersFilter("t = 1")))
                .isInstanceOf(RowRewriteException.class)
                .extracting(e -> ((RowRewriteException) e).getReason())
                .isEqualTo(RowRewriteException.Reason.UNSUPPORTED_NODE);
    }

    @Test
    @DisplayName("rejects data-modifying CTEs")
    void rejectsDataModifyingCte() {
        assertThatThrownBy(() -> engine.rewrite(
                "WITH d AS (DELETE FROM sales.orders RETURNING *) SELECT * FROM d",
                SCHEMA, ordersFilter("t = 1")))
                .isInstanceOf(RowRewriteException.class)
                .extracting(e -> ((RowRewriteException) e).getReason())
                .isEqualTo(RowRewriteException.Reason.UNSUPPORTED_NODE);
    }

    @Test
    @DisplayName("rejects locking clauses on filtered queries")
    void rejectsLockingClause() {
        assertThatThrownBy(() -> engine.rewrite(
                "SELECT * FROM sales.orders FOR UPDATE", SCHEMA, ordersFilter("t = 1")))
                .isInstanceOf(RowRewriteException.class)
                .extracting(e -> ((RowRewriteException) e).getReason())
                .isEqualTo(RowRewriteException.Reason.UNSUPPORTED_NODE);
    }

    @Test
    @DisplayName("rejects SELECT INTO on filtered queries")
    void rejectsSelectInto() {
        assertThatThrownBy(() -> engine.rewrite(
                "SELECT * INTO backup FROM sales.orders", SCHEMA, ordersFilter("t = 1")))
                .isInstanceOf(RowRewriteException.class)
                .extracting(e -> ((RowRewriteException) e).getReason())
                .isEqualTo(RowRewriteException.Reason.UNSUPPORTED_NODE);
    }

    @Test
    @DisplayName("rejects unqualified tables when the data source has no default schema")
    void rejectsUnresolvableSchema() {
        assertThatThrownBy(() -> engine.rewrite(
                "SELECT * FROM orders", null, ordersFilter("t = 1")))
                .isInstanceOf(RowRewriteException.class)
                .extracting(e -> ((RowRewriteException) e).getReason())
                .isEqualTo(RowRewriteException.Reason.SCHEMA_UNRESOLVED);
    }

    @Test
    @DisplayName("rejects schema-qualified column references to protected tables")
    void rejectsSchemaQualifiedColumns() {
        assertThatThrownBy(() -> engine.rewrite(
                "SELECT sales.orders.id FROM sales.orders", SCHEMA, ordersFilter("t = 1")))
                .isInstanceOf(RowRewriteException.class)
                .extracting(e -> ((RowRewriteException) e).getReason())
                .isEqualTo(RowRewriteException.Reason.AMBIGUOUS_REF);
    }

    @Test
    @DisplayName("rejects a predicate with a subquery")
    void rejectsPredicateSubquery() {
        assertThatThrownBy(() -> engine.rewrite(
                "SELECT * FROM sales.orders", SCHEMA,
                ordersFilter("id IN (SELECT id FROM other)")))
                .isInstanceOf(RowRewriteException.class)
                .extracting(e -> ((RowRewriteException) e).getReason())
                .isEqualTo(RowRewriteException.Reason.UNSUPPORTED_NODE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"tenant_id =", "tenant_id = 'unclosed", "AND AND"})
    @DisplayName("rejects a malformed predicate")
    void rejectsMalformedPredicate(String predicate) {
        assertThatThrownBy(() -> engine.rewrite(
                "SELECT * FROM sales.orders", SCHEMA, ordersFilter(predicate)))
                .isInstanceOf(RowRewriteException.class)
                .extracting(e -> ((RowRewriteException) e).getReason())
                .isEqualTo(RowRewriteException.Reason.PARSE_ERROR);
    }

    @Test
    @DisplayName("rejects SQL that cannot be parsed while filtering")
    void rejectsUnparseableSql() {
        assertThatThrownBy(() -> engine.rewrite(
                "SELECT FROM WHERE", SCHEMA, ordersFilter("t = 1")))
                .isInstanceOf(RowRewriteException.class)
                .extracting(e -> ((RowRewriteException) e).getReason())
                .isEqualTo(RowRewriteException.Reason.PARSE_ERROR);
    }

    @Test
    @DisplayName("assertRewritten accepts matching bindings")
    void assertAcceptsMatchingBindings() {
        assertThatCode(() -> engine.assertRewritten(
                "SELECT * FROM (SELECT * FROM sales.orders WHERE tenant_id = 'a') orders WHERE x = ?",
                SCHEMA, Set.of(ORDERS), 1))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("assertRewritten ignores placeholders inside literals and comments")
    void assertIgnoresQuotedPlaceholders() {
        assertThatCode(() -> engine.assertRewritten(
                "SELECT '?' AS a, \"?\" AS b /* ? */ FROM sales.orders -- ?",
                SCHEMA, Set.of(), 0))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("assertRewritten rejects a changed placeholder count")
    void assertRejectsBindingMismatch() {
        assertThatThrownBy(() -> engine.assertRewritten("SELECT * FROM t WHERE a = ?", SCHEMA, Set.of(), 2))
                .isInstanceOf(RowRewriteException.class)
                .extracting(e -> ((RowRewriteException) e).getReason())
                .isEqualTo(RowRewriteException.Reason.BINDING_MISMATCH);
    }

    @Test
    @DisplayName("assertRewritten rejects unparseable output")
    void assertRejectsUnparseableOutput() {
        assertThatThrownBy(() -> engine.assertRewritten("SELECT FROM", SCHEMA, Set.of(ORDERS), 0))
                .isInstanceOf(RowRewriteException.class)
                .extracting(e -> ((RowRewriteException) e).getReason())
                .isEqualTo(RowRewriteException.Reason.PARSE_ERROR);
    }

    @Test
    @DisplayName("assertRewritten rejects output that lost a protected table")
    void assertRejectsLostProtectedTable() {
        assertThatThrownBy(() -> engine.assertRewritten(
                "SELECT * FROM sales.customers", SCHEMA, Set.of(ORDERS), 0))
                .isInstanceOf(RowRewriteException.class)
                .extracting(e -> ((RowRewriteException) e).getReason())
                .isEqualTo(RowRewriteException.Reason.RESIDUAL_PROTECTED_TABLE);
    }
}
