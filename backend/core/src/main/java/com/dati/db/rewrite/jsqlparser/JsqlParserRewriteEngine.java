package com.dati.db.rewrite.jsqlparser;

import com.dati.db.rewrite.RewriteResult;
import com.dati.db.rewrite.RowRewriteException;
import com.dati.db.rewrite.SqlPlaceholderCounter;
import com.dati.db.rewrite.SqlRewriteEngine;
import com.dati.db.rewrite.TableKey;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.ParenthesedStatement;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.Statements;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.Distinct;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.OrderByElement;
import net.sf.jsqlparser.statement.select.ParenthesedFromItem;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.select.SetOperationList;
import net.sf.jsqlparser.statement.select.Values;
import net.sf.jsqlparser.statement.select.WithItem;
import net.sf.jsqlparser.util.TablesNamesFinder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Filters protected tables by replacing each reference with
 * {@code (SELECT * FROM table WHERE predicate) alias}.
 */
@Component
public class JsqlParserRewriteEngine implements SqlRewriteEngine {

    @Override
    public RewriteResult rewrite(String sql, String defaultSchema, Map<TableKey, String> filtersByTable) {
        if (filtersByTable == null || filtersByTable.isEmpty()) {
            return new RewriteResult(sql, false);
        }
        if (sql == null || sql.isBlank()) {
            throw new RowRewriteException(RowRewriteException.Reason.PARSE_ERROR, "SQL is empty");
        }
        Rewriter rewriter = new Rewriter(blankToNull(defaultSchema), filtersByTable);
        Statements statements = rewriter.parse(sql);
        for (Statement statement : statements) {
            if (!(statement instanceof Select select)) {
                throw new RowRewriteException(RowRewriteException.Reason.UNSUPPORTED_NODE,
                        "only SELECT statements can be row-filtered: "
                                + statement.getClass().getSimpleName());
            }
            rewriter.rewriteSelect(select);
        }
        if (!rewriter.applied) {
            return new RewriteResult(sql, false);
        }
        rewriter.rejectUnsupportedClauses();
        rewriter.verifyEveryProtectedTableWasWrapped(statements);
        String rewritten = statements.stream()
                .map(Statement::toString)
                .collect(Collectors.joining(";\n"));
        return new RewriteResult(rewritten, true);
    }

    @Override
    public void assertRewritten(String rewrittenSql, String defaultSchema,
                                Set<TableKey> protectedTables, int bindingCount) {
        if (rewrittenSql == null || rewrittenSql.isBlank()) {
            throw new RowRewriteException(RowRewriteException.Reason.PARSE_ERROR, "SQL is empty");
        }
        int placeholders = SqlPlaceholderCounter.count(rewrittenSql);
        if (placeholders != bindingCount) {
            throw new RowRewriteException(RowRewriteException.Reason.BINDING_MISMATCH,
                    "placeholder count changed: expected " + bindingCount + ", found " + placeholders);
        }
        if (protectedTables == null || protectedTables.isEmpty()) {
            return;
        }
        Statements statements;
        try {
            statements = CCJSqlParserUtil.parseStatements(rewrittenSql);
        } catch (JSQLParserException | RuntimeException e) {
            throw new RowRewriteException(RowRewriteException.Reason.PARSE_ERROR,
                    "cannot parse the rewritten SQL", e);
        }
        Set<TableKey> found = new java.util.LinkedHashSet<>();
        for (Statement statement : statements) {
            Collector collector = new Collector();
            try {
                collector.getTables(statement);
            } catch (RuntimeException e) {
                throw new RowRewriteException(RowRewriteException.Reason.UNSUPPORTED_NODE,
                        "cannot verify the rewritten SQL", e);
            }
            String schema = blankToNull(defaultSchema);
            for (Table table : collector.tables) {
                String effectiveSchema = table.getUnquotedSchemaName() != null
                        ? table.getUnquotedSchemaName()
                        : schema;
                if (effectiveSchema != null) {
                    found.add(new TableKey(effectiveSchema, table.getUnquotedName()));
                }
            }
        }
        for (TableKey key : protectedTables) {
            if (!found.contains(key)) {
                throw new RowRewriteException(RowRewriteException.Reason.RESIDUAL_PROTECTED_TABLE,
                        "rewritten SQL no longer references protected table " + key.qualifiedName());
            }
        }
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static final class Rewriter {

        private final String defaultSchema;
        private final Map<TableKey, String> filtersByTable;
        private final Set<Table> wrappedTables = Collections.newSetFromMap(new IdentityHashMap<>());
        private boolean applied;
        private boolean lockingClause;
        private boolean selectInto;

        private Rewriter(String defaultSchema, Map<TableKey, String> filtersByTable) {
            this.defaultSchema = defaultSchema;
            this.filtersByTable = filtersByTable;
        }

        private Statements parse(String sql) {
            try {
                return CCJSqlParserUtil.parseStatements(sql);
            } catch (JSQLParserException | RuntimeException e) {
                throw new RowRewriteException(RowRewriteException.Reason.PARSE_ERROR,
                        "cannot parse SQL", e);
            }
        }

        private void rejectUnsupportedClauses() {
            if (lockingClause) {
                throw new RowRewriteException(RowRewriteException.Reason.UNSUPPORTED_NODE,
                        "locking clause on a filtered query");
            }
            if (selectInto) {
                throw new RowRewriteException(RowRewriteException.Reason.UNSUPPORTED_NODE,
                        "SELECT INTO on a filtered query");
            }
        }

        private void rewriteSelect(Select select) {
            if (select == null) {
                return;
            }
            rewriteWithItems(select);
            if (hasLockingClause(select)) {
                lockingClause = true;
            }
            if (select instanceof PlainSelect plainSelect) {
                rewritePlainSelect(plainSelect);
            } else if (select instanceof SetOperationList setOperationList) {
                if (setOperationList.getSelects() != null) {
                    for (Select branch : setOperationList.getSelects()) {
                        rewriteSelect(branch);
                    }
                }
                rewriteOrderBy(setOperationList.getOrderByElements());
            } else if (select instanceof ParenthesedSelect parenthesedSelect) {
                rewriteSelect(parenthesedSelect.getSelect());
            } else if (!(select instanceof Values)) {
                throw new RowRewriteException(RowRewriteException.Reason.UNSUPPORTED_NODE,
                        "unsupported select node: " + select.getClass().getSimpleName());
            }
        }

        private void rewriteWithItems(Select select) {
            if (select.getWithItemsList() == null) {
                return;
            }
            for (WithItem<?> withItem : select.getWithItemsList()) {
                ParenthesedStatement body = withItem.getParenthesedStatement();
                if (!(body instanceof ParenthesedSelect parenthesedSelect)) {
                    throw new RowRewriteException(RowRewriteException.Reason.UNSUPPORTED_NODE,
                            "data-modifying CTE");
                }
                rewriteSelect(parenthesedSelect.getSelect());
            }
        }

        private void rewritePlainSelect(PlainSelect select) {
            if ((select.getIntoTables() != null && !select.getIntoTables().isEmpty())
                    || select.getIntoTempTable() != null) {
                selectInto = true;
            }
            rewriteFromItem(select.getFromItem(), select::setFromItem);
            rewriteJoins(select.getJoins());
            if (select.getSelectItems() != null) {
                for (SelectItem<?> item : select.getSelectItems()) {
                    rewriteExpression(item.getExpression());
                }
            }
            rewriteExpression(select.getWhere());
            rewriteExpression(select.getHaving());
            if (select.getGroupBy() != null && select.getGroupBy().getGroupByExpressionList() != null) {
                var groupByExpressions = select.getGroupBy().getGroupByExpressionList();
                for (Object expression : groupByExpressions) {
                    rewriteExpression((Expression) expression);
                }
            }
            rewriteOrderBy(select.getOrderByElements());
            Distinct distinct = select.getDistinct();
            if (distinct != null && distinct.getOnSelectItems() != null) {
                for (SelectItem<?> item : distinct.getOnSelectItems()) {
                    rewriteExpression(item.getExpression());
                }
            }
        }

        private void rewriteOrderBy(List<OrderByElement> orderByElements) {
            if (orderByElements == null) {
                return;
            }
            for (OrderByElement element : orderByElements) {
                rewriteExpression(element.getExpression());
            }
        }

        private void rewriteJoins(List<Join> joins) {
            if (joins == null) {
                return;
            }
            for (Join join : joins) {
                rewriteFromItem(join.getRightItem(), join::setRightItem);
                var onExpressions = join.getOnExpressions();
                if (onExpressions == null) {
                    continue;
                }
                for (Expression expression : onExpressions) {
                    rewriteExpression(expression);
                }
            }
        }

        private void rewriteFromItem(FromItem item, Consumer<FromItem> setter) {
            switch (item) {
                case Table table -> rewriteTable(table, setter);
                case ParenthesedSelect parenthesedSelect -> rewriteSelect(parenthesedSelect.getSelect());
                case ParenthesedFromItem parenthesedFromItem -> {
                    rewriteFromItem(parenthesedFromItem.getFromItem(), parenthesedFromItem::setFromItem);
                    rewriteJoins(parenthesedFromItem.getJoins());
                }
                case null, default -> {
                }
            }
        }

        private void rewriteTable(Table table, Consumer<FromItem> setter) {
            TableKey key = resolve(table);
            String predicateSql = filtersByTable.get(key);
            if (predicateSql == null) {
                return;
            }
            Alias originalAlias = table.getAlias();
            String aliasName = originalAlias != null ? originalAlias.getName() : table.getName();
            table.setAlias(null);

            PlainSelect inner = new PlainSelect();
            inner.addSelectItems(new AllColumns());
            inner.setFromItem(table);
            inner.setWhere(parsePredicate(predicateSql));

            ParenthesedSelect derived = new ParenthesedSelect();
            derived.setSelect(inner);
            derived.setAlias(new Alias(aliasName, false));
            setter.accept(derived);

            wrappedTables.add(table);
            applied = true;
        }

        private void rewriteExpression(Expression expression) {
            if (expression == null) {
                return;
            }
            expression.accept(new ExpressionVisitorAdapter<Void>() {
                @Override
                public <S> Void visit(Select select, S context) {
                    rewriteSelect(select);
                    return null;
                }

                @Override
                public <S> Void visit(ParenthesedSelect select, S context) {
                    rewriteSelect(select.getSelect());
                    return null;
                }

                @Override
                public <S> Void visit(net.sf.jsqlparser.schema.Column column, S context) {
                    rejectSchemaQualifiedColumn(column);
                    return null;
                }
            }, null);
        }

        private void rejectSchemaQualifiedColumn(net.sf.jsqlparser.schema.Column column) {
            Table qualifier = column.getTable();
            if (qualifier == null || qualifier.getSchemaName() == null || qualifier.getName() == null) {
                return;
            }
            TableKey key = new TableKey(qualifier.getUnquotedSchemaName(), qualifier.getUnquotedName());
            if (filtersByTable.containsKey(key)) {
                throw new RowRewriteException(RowRewriteException.Reason.AMBIGUOUS_REF,
                        "schema-qualified column reference to protected table " + key.qualifiedName());
            }
        }

        private TableKey resolve(Table table) {
            String schema = table.getUnquotedSchemaName();
            if (schema == null || schema.isBlank()) {
                schema = defaultSchema;
            }
            if (schema == null) {
                throw new RowRewriteException(RowRewriteException.Reason.SCHEMA_UNRESOLVED,
                        "cannot resolve schema for table " + table.getUnquotedName());
            }
            return new TableKey(schema, table.getUnquotedName());
        }

        private static boolean hasLockingClause(Select select) {
            return select.getForMode() != null
                    || select.getForUpdateTable() != null
                    || select.isNoWait()
                    || select.isSkipLocked()
                    || select.getWait() != null;
        }

        private static Expression parsePredicate(String predicateSql) {
            Expression expression;
            try {
                expression = CCJSqlParserUtil.parseCondExpression(predicateSql);
            } catch (JSQLParserException | RuntimeException e) {
                throw new RowRewriteException(RowRewriteException.Reason.PARSE_ERROR,
                        "cannot parse policy predicate", e);
            }
            if (!isCompleteCondition(expression)) {
                throw new RowRewriteException(RowRewriteException.Reason.PARSE_ERROR,
                        "policy predicate is not a complete condition");
            }
            if (containsSubSelect(expression)) {
                throw new RowRewriteException(RowRewriteException.Reason.UNSUPPORTED_NODE,
                        "policy predicate contains a subquery");
            }
            return expression;
        }

        /**
         * {@code parseCondExpression} accepts a truncated comparison such as
         * {@code "tenant_id ="} and returns its bare left operand; that is not a condition.
         */
        private static boolean isCompleteCondition(Expression expression) {
            return !(expression instanceof net.sf.jsqlparser.schema.Column
                    || expression instanceof net.sf.jsqlparser.expression.StringValue
                    || expression instanceof net.sf.jsqlparser.expression.LongValue
                    || expression instanceof net.sf.jsqlparser.expression.DoubleValue
                    || expression instanceof net.sf.jsqlparser.expression.BooleanValue
                    || expression instanceof net.sf.jsqlparser.expression.NullValue
                    || expression instanceof net.sf.jsqlparser.expression.Function
                    || expression instanceof net.sf.jsqlparser.expression.CaseExpression);
        }

        private static boolean containsSubSelect(Expression expression) {
            SubSelectDetector detector = new SubSelectDetector();
            expression.accept(detector, null);
            return detector.found;
        }

        /**
         * Collects every table reference from the final AST and fails when a protected
         * reference was not replaced by a derived table. Identity comparison matters:
         * the tables moved into generated derived tables are the only allowed occurrences.
         */
        private void verifyEveryProtectedTableWasWrapped(Statements statements) {
            for (Statement statement : statements) {
                Collector collector = new Collector();
                try {
                    collector.getTables(statement);
                } catch (RuntimeException e) {
                    throw new RowRewriteException(RowRewriteException.Reason.UNSUPPORTED_NODE,
                            "cannot verify the rewritten SQL", e);
                }
                for (Table table : collector.tables) {
                    if (table.getUnquotedSchemaName() == null && defaultSchema == null) {
                        continue;
                    }
                    TableKey key = resolve(table);
                    if (filtersByTable.containsKey(key) && !wrappedTables.contains(table)) {
                        throw new RowRewriteException(
                                RowRewriteException.Reason.RESIDUAL_PROTECTED_TABLE,
                                "table " + key.qualifiedName() + " was not filtered");
                    }
                }
            }
        }
    }

    private static final class Collector extends TablesNamesFinder<Void> {

        private final List<Table> tables = new ArrayList<>();

        @Override
        public <S> Void visit(Table table, S context) {
            tables.add(table);
            return null;
        }
    }

    private static final class SubSelectDetector extends ExpressionVisitorAdapter<Void> {

        private boolean found;

        @Override
        public <S> Void visit(Select select, S context) {
            found = true;
            return null;
        }

        @Override
        public <S> Void visit(ParenthesedSelect select, S context) {
            found = true;
            return null;
        }
    }
}
