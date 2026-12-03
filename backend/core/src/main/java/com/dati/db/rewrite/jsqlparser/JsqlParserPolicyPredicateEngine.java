package com.dati.db.rewrite.jsqlparser;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.SystemVariableNames;
import com.dati.db.DbType;
import com.dati.permission.domain.model.UserAttributeState;
import com.dati.permission.domain.model.UserAttributeType;
import com.dati.permission.domain.service.PolicyPredicateEngine;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.BooleanValue;
import net.sf.jsqlparser.expression.DoubleValue;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.NotExpression;
import net.sf.jsqlparser.expression.NullValue;
import net.sf.jsqlparser.expression.SignedExpression;
import net.sf.jsqlparser.expression.StringValue;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.relational.Between;
import net.sf.jsqlparser.expression.operators.relational.ComparisonOperator;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.GreaterThan;
import net.sf.jsqlparser.expression.operators.relational.GreaterThanEquals;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.expression.operators.relational.IsNullExpression;
import net.sf.jsqlparser.expression.operators.relational.LikeExpression;
import net.sf.jsqlparser.expression.operators.relational.MinorThan;
import net.sf.jsqlparser.expression.operators.relational.MinorThanEquals;
import net.sf.jsqlparser.expression.operators.relational.NotEqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.util.deparser.ExpressionDeParser;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * JSqlParser-backed row policy predicate engine. Parsing stays in this package so the
 * permission module remains independent of the SQL parser.
 */
@Component
public class JsqlParserPolicyPredicateEngine implements PolicyPredicateEngine {

    private static final int MAX_PREDICATE_LENGTH = 4000;

    @Override
    public Validation validate(String predicateSql, Map<String, String> columnTypes,
                               Map<String, UserAttributeType> attributeTypes) {
        String trimmed = predicateSql == null ? "" : predicateSql.trim();
        if (trimmed.isEmpty()) {
            throw invalid("predicate is required");
        }
        if (trimmed.length() > MAX_PREDICATE_LENGTH) {
            throw invalid("predicate exceeds " + MAX_PREDICATE_LENGTH + " characters");
        }
        Expression expression = parse(trimmed);
        if (!isCondition(expression)) {
            throw invalid("predicate must be a boolean condition");
        }
        ValidationContext context = new ValidationContext(columnTypes, attributeTypes);
        context.validate(expression);
        return new Validation(Set.copyOf(context.attributeKeys), List.copyOf(context.warnings),
                isFormRepresentable(expression));
    }

    @Override
    public String render(String predicateSql, Map<String, UserAttributeState> attributes,
                         Map<String, Object> systemVariables, DbType dbType) {
        Expression expression = parse(predicateSql);
        DbType dialect = dbType == null ? DbType.UNKNOWN : dbType;
        ExpressionDeParser deparser = new ExpressionDeParser() {
            @Override
            public <S> StringBuilder visit(Column column, S context) {
                String replacement = replacement(column, attributes, systemVariables, dialect);
                if (replacement != null) {
                    buffer.append(replacement);
                    return buffer;
                }
                return super.visit(column, context);
            }
        };
        expression.accept(deparser, null);
        return deparser.getBuffer().toString();
    }

    private static Expression parse(String predicateSql) {
        try {
            return CCJSqlParserUtil.parseCondExpression(predicateSql);
        } catch (JSQLParserException | RuntimeException e) {
            throw invalid("cannot parse predicate: " + e.getMessage());
        }
    }

    private static String replacement(Column column, Map<String, UserAttributeState> attributes,
                                      Map<String, Object> systemVariables, DbType dbType) {
        Table table = column.getTable();
        String name = column.getUnquotedColumnName();
        if (table != null) {
            if (table.getUnquotedSchemaName() != null) {
                return null;
            }
            String qualifier = table.getUnquotedName();
            if ("_attr".equals(qualifier)) {
                return attributeLiteral(attributes.get(name), dbType);
            }
            if ("_user".equals(qualifier)) {
                return stringLiteral(systemVariables.get("_user." + name), dbType);
            }
            return null;
        }
        if ("_now".equals(name) || "_date".equals(name)) {
            return stringLiteral(systemVariables.get(name), dbType);
        }
        return null;
    }

    private static String attributeLiteral(UserAttributeState state, DbType dbType) {
        if (state == null || state.valueText() == null) {
            return "NULL";
        }
        String value = state.valueText();
        return switch (state.definition().getType()) {
            case STRING -> stringLiteral(value, dbType);
            case NUMBER -> numberLiteral(value);
            case BOOLEAN -> booleanLiteral(value);
        };
    }

    private static String numberLiteral(String value) {
        try {
            return new BigDecimal(value).toPlainString();
        } catch (NumberFormatException e) {
            return "NULL";
        }
    }

    private static String booleanLiteral(String value) {
        if ("true".equalsIgnoreCase(value)) {
            return "TRUE";
        }
        if ("false".equalsIgnoreCase(value)) {
            return "FALSE";
        }
        return "NULL";
    }

    private static String stringLiteral(Object value, DbType dbType) {
        if (value == null) {
            return "NULL";
        }
        String text = value.toString();
        if (text.chars().anyMatch(Character::isISOControl)) {
            throw invalid("attribute value contains control characters");
        }
        String escaped = text.replace("'", "''");
        if (dbType == DbType.MYSQL || dbType == DbType.MARIADB
                || dbType == DbType.DORIS) {
            escaped = escaped.replace("\\", "\\\\");
        }
        return "'" + escaped + "'";
    }

    private static boolean isCondition(Expression expression) {
        if (expression instanceof AndExpression || expression instanceof OrExpression) {
            return true;
        }
        if (expression instanceof NotExpression not) {
            return isCondition(not.getExpression());
        }
        if (expression instanceof ParenthesedExpressionList<?> parenthesized) {
            return parenthesized.size() == 1 && isCondition(parenthesized.getFirst());
        }
        if (expression instanceof ComparisonOperator comparison) {
            return isSupportedComparison(comparison);
        }
        return expression instanceof InExpression
                || expression instanceof LikeExpression
                || expression instanceof Between
                || expression instanceof IsNullExpression;
    }

    private static boolean isFormRepresentable(Expression expression) {
        if (expression instanceof AndExpression and) {
            return isFormRepresentable(and.getLeftExpression())
                    && isFormRepresentable(and.getRightExpression());
        }
        if (expression instanceof OrExpression
                || expression instanceof NotExpression
                || expression instanceof ParenthesedExpressionList<?>) {
            return false;
        }
        return isSupportedComparison(expression)
                || expression instanceof InExpression
                || expression instanceof LikeExpression
                || expression instanceof Between
                || expression instanceof IsNullExpression;
    }

    private static boolean isSupportedComparison(Expression expression) {
        return expression instanceof EqualsTo
                || expression instanceof NotEqualsTo
                || expression instanceof GreaterThan
                || expression instanceof GreaterThanEquals
                || expression instanceof MinorThan
                || expression instanceof MinorThanEquals;
    }

    private static boolean isLiteral(Expression expression) {
        return expression instanceof StringValue
                || expression instanceof LongValue
                || expression instanceof DoubleValue
                || expression instanceof BooleanValue
                || expression instanceof NullValue
                || isSignedNumber(expression);
    }

    private static boolean isSignedNumber(Expression expression) {
        return expression instanceof SignedExpression signed
                && (signed.getExpression() instanceof LongValue
                    || signed.getExpression() instanceof DoubleValue);
    }

    private static DatiException invalid(String reason) {
        return new DatiException(ErrorCode.ROW_POLICY_INVALID, reason);
    }

    private enum Family {
        STRING, NUMBER, BOOLEAN
    }

    private static final class ValidationContext {

        private final Map<String, String> columnTypes;
        private final Map<String, UserAttributeType> attributeTypes;
        private final Set<String> attributeKeys = new LinkedHashSet<>();
        private final Set<String> warnings = new LinkedHashSet<>();

        private ValidationContext(Map<String, String> columnTypes,
                                  Map<String, UserAttributeType> attributeTypes) {
            this.columnTypes = columnTypes;
            this.attributeTypes = attributeTypes;
        }

        private void validate(Expression expression) {
            switch (expression) {
                case null -> throw invalid("predicate contains an empty expression");
                case AndExpression and -> {
                    validate(and.getLeftExpression());
                    validate(and.getRightExpression());
                    return;
                }
                case OrExpression or -> {
                    validate(or.getLeftExpression());
                    validate(or.getRightExpression());
                    return;
                }
                case NotExpression not -> {
                    validate(not.getExpression());
                    return;
                }
                case ParenthesedExpressionList<?> parenthesized -> {
                    if (parenthesized.size() != 1) {
                        throw invalid("parenthesized expression must contain exactly one condition");
                    }
                    validate(parenthesized.getFirst());
                    return;
                }
                case ComparisonOperator comparison -> {
                    validateComparison(comparison);
                    return;
                }
                case InExpression in -> {
                    requireColumn(in.getLeftExpression(), "IN");
                    validateInList(in.getRightExpression());
                    return;
                }
                case LikeExpression like -> {
                    requireColumn(like.getLeftExpression(), "LIKE");
                    validateOperand(like.getRightExpression());
                    if (like.getEscape() != null) {
                        throw invalid("LIKE ESCAPE is not supported");
                    }
                    warnLike(like.getRightExpression());
                    return;
                }
                case Between between -> {
                    requireColumn(between.getLeftExpression(), "BETWEEN");
                    validateOperand(between.getBetweenExpressionStart());
                    validateOperand(between.getBetweenExpressionEnd());
                    warnIfMismatch(between.getLeftExpression(), between.getBetweenExpressionStart());
                    warnIfMismatch(between.getLeftExpression(), between.getBetweenExpressionEnd());
                    return;
                }
                case IsNullExpression isNull -> {
                    requireColumn(isNull.getLeftExpression(), "IS NULL");
                    return;
                }
                default -> {
                }
            }
            throw invalid("unsupported expression: " + expression.getClass().getSimpleName());
        }

        private void validateComparison(ComparisonOperator comparison) {
            if (!isSupportedComparison(comparison)) {
                throw invalid("unsupported comparison operator: " + comparison.getStringExpression());
            }
            validateOperand(comparison.getLeftExpression());
            validateOperand(comparison.getRightExpression());
            warnIfMismatch(comparison.getLeftExpression(), comparison.getRightExpression());
        }

        private void validateOperand(Expression expression) {
            if (expression == null) {
                throw invalid("comparison operand is empty");
            }
            if (expression instanceof Column column) {
                validateColumn(column);
                return;
            }
            if (isLiteral(expression)) {
                return;
            }
            throw invalid("operand must be a column, literal or variable: " + expression);
        }

        private void validateInList(Expression right) {
            if (!(right instanceof ExpressionList<?> list)) {
                throw invalid("IN requires a literal list");
            }
            if (list.isEmpty()) {
                throw invalid("IN list must not be empty");
            }
            for (Expression item : list) {
                if (!isLiteral(item)) {
                    throw invalid("IN list may contain only literals");
                }
            }
        }

        private void requireColumn(Expression expression, String operator) {
            if (!(expression instanceof Column column)) {
                throw invalid(operator + " requires a table column on the left side");
            }
            validateColumn(column);
            if (isVariable(column)) {
                throw invalid(operator + " cannot be applied to a variable");
            }
        }

        private void validateColumn(Column column) {
            Table table = column.getTable();
            String name = column.getUnquotedColumnName();
            if (table != null) {
                if (table.getUnquotedSchemaName() != null) {
                    throw invalid("schema-qualified column references are not allowed: " + column);
                }
                String qualifier = table.getUnquotedName();
                if ("_attr".equals(qualifier)) {
                    if (name == null || !attributeTypes.containsKey(name)) {
                        throw invalid("unknown attribute: " + name);
                    }
                    attributeKeys.add(name);
                    return;
                }
                if ("_user".equals(qualifier)) {
                    if (name == null || !SystemVariableNames.USER.contains("_user." + name)) {
                        throw invalid("unknown user variable: " + column);
                    }
                    return;
                }
                throw invalid("qualified column references are not allowed: " + column);
            }
            if (name == null) {
                throw invalid("column name is required");
            }
            if (SystemVariableNames.ALL.contains(name)) {
                return;
            }
            if (!columnTypes.containsKey(name)) {
                throw invalid("unknown column: " + name);
            }
        }

        private void warnIfMismatch(Expression left, Expression right) {
            String leftAttribute = attributeKey(left);
            String rightColumn = columnName(right);
            if (leftAttribute != null && rightColumn != null) {
                warnType(rightColumn, leftAttribute);
            }
            String rightAttribute = attributeKey(right);
            String leftColumn = columnName(left);
            if (rightAttribute != null && leftColumn != null) {
                warnType(leftColumn, rightAttribute);
            }
        }

        private void warnLike(Expression right) {
            String attribute = attributeKey(right);
            if (attribute != null && attributeTypes.get(attribute) != UserAttributeType.STRING) {
                warnings.add("attribute '" + attribute + "' is "
                        + attributeTypes.get(attribute) + " but LIKE expects a string");
            }
        }

        private void warnType(String columnName, String attributeKey) {
            String columnType = columnTypes.get(columnName);
            if (columnType == null || columnType.isBlank()) {
                return;
            }
            UserAttributeType attributeType = attributeTypes.get(attributeKey);
            if (attributeType == null) {
                return;
            }
            Family columnFamily = familyOfColumn(columnType);
            Family attributeFamily = familyOfAttribute(attributeType);
            if (columnFamily != attributeFamily) {
                warnings.add("attribute '" + attributeKey + "' is " + attributeType
                        + " but column '" + columnName + "' is " + columnType);
            }
        }

        private static String attributeKey(Expression expression) {
            if (expression instanceof Column column
                    && column.getTable() != null
                    && column.getTable().getUnquotedSchemaName() == null
                    && "_attr".equals(column.getTable().getUnquotedName())) {
                return column.getUnquotedColumnName();
            }
            return null;
        }

        private static String columnName(Expression expression) {
            if (expression instanceof Column column
                    && column.getTable() == null
                    && !SystemVariableNames.ALL.contains(column.getUnquotedColumnName())) {
                return column.getUnquotedColumnName();
            }
            return null;
        }

        private static boolean isVariable(Column column) {
            if (column.getTable() != null) {
                return "_attr".equals(column.getTable().getUnquotedName())
                        || "_user".equals(column.getTable().getUnquotedName());
            }
            return SystemVariableNames.ALL.contains(column.getUnquotedColumnName());
        }

        private static Family familyOfAttribute(UserAttributeType type) {
            return switch (type) {
                case STRING -> Family.STRING;
                case NUMBER -> Family.NUMBER;
                case BOOLEAN -> Family.BOOLEAN;
            };
        }

        private static Family familyOfColumn(String type) {
            String normalized = type.toLowerCase(Locale.ROOT);
            if (normalized.contains("bool") || normalized.equals("bit")) {
                return Family.BOOLEAN;
            }
            if (normalized.contains("int")
                    || normalized.contains("decimal")
                    || normalized.contains("numeric")
                    || normalized.contains("number")
                    || normalized.contains("float")
                    || normalized.contains("double")
                    || normalized.contains("real")
                    || normalized.contains("serial")
                    || normalized.contains("money")) {
                return Family.NUMBER;
            }
            return Family.STRING;
        }
    }
}
