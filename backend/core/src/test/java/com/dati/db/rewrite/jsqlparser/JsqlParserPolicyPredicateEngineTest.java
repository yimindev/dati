package com.dati.db.rewrite.jsqlparser;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.db.DbType;
import com.dati.permission.domain.model.UserAttributeDef;
import com.dati.permission.domain.model.UserAttributeState;
import com.dati.permission.domain.model.UserAttributeType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("JSqlParser row policy predicate engine")
class JsqlParserPolicyPredicateEngineTest {

    private final JsqlParserPolicyPredicateEngine engine = new JsqlParserPolicyPredicateEngine();

    @Test
    @DisplayName("accepts an attribute comparison and reports form representability")
    void acceptsAttributeComparison() {
        var result = engine.validate(
                "tenant_id = _attr.org",
                Map.of("tenant_id", "VARCHAR"),
                Map.of("org", UserAttributeType.STRING));

        assertThat(result.attributeKeys()).containsExactly("org");
        assertThat(result.warnings()).isEmpty();
        assertThat(result.formRepresentable()).isTrue();
    }

    @Test
    @DisplayName("accepts nested conditions with system variables")
    void acceptsNestedConditionsWithSystemVariables() {
        var result = engine.validate(
                "owner_id = _user.id AND (status = 'published' OR created_at >= _date)",
                Map.of("owner_id", "VARCHAR", "status", "VARCHAR", "created_at", "TIMESTAMP"),
                Map.of());

        assertThat(result.attributeKeys()).isEmpty();
        assertThat(result.formRepresentable()).isFalse();
    }

    @Test
    @DisplayName("accepts IN, LIKE, BETWEEN and IS NULL")
    void acceptsInLikeBetweenAndIsNull() {
        var result = engine.validate(
                "region IN ('cn', 'sg') AND name LIKE 'a%' AND level BETWEEN 1 AND 10 AND name IS NOT NULL",
                Map.of("region", "VARCHAR", "name", "VARCHAR", "level", "INT"),
                Map.of());

        assertThat(result.warnings()).isEmpty();
        assertThat(result.formRepresentable()).isTrue();
    }

    @Test
    @DisplayName("accepts a parenthesized condition")
    void acceptsParenthesizedCondition() {
        var result = engine.validate(
                "(tenant_id = 'acme')",
                Map.of("tenant_id", "VARCHAR"),
                Map.of());

        assertThat(result.formRepresentable()).isFalse();
    }

    @Test
    @DisplayName("accepts negative numeric literals")
    void acceptsNegativeNumericLiteral() {
        var result = engine.validate(
                "level > -1",
                Map.of("level", "INT"),
                Map.of());

        assertThat(result.warnings()).isEmpty();
    }

    @Test
    @DisplayName("rejects an unknown column")
    void rejectsUnknownColumn() {
        assertInvalid("missing = 'x'", Map.of("tenant_id", "VARCHAR"), Map.of(),
                "unknown column");
    }

    @Test
    @DisplayName("rejects an unknown attribute")
    void rejectsUnknownAttribute() {
        assertInvalid("tenant_id = _attr.missing", Map.of("tenant_id", "VARCHAR"),
                Map.of("org", UserAttributeType.STRING), "unknown attribute");
    }

    @Test
    @DisplayName("rejects a qualified column")
    void rejectsQualifiedColumn() {
        assertInvalid("o.tenant_id = 'acme'", Map.of("tenant_id", "VARCHAR"), Map.of(),
                "qualified column");
    }

    @Test
    @DisplayName("rejects an unknown user variable")
    void rejectsUnknownUserVariable() {
        assertInvalid("owner_id = _user.role", Map.of("owner_id", "VARCHAR"), Map.of(),
                "unknown user variable");
    }

    @Test
    @DisplayName("rejects IS NULL on an attribute")
    void rejectsIsNullOnAttribute() {
        assertInvalid("_attr.org IS NULL", Map.of("tenant_id", "VARCHAR"),
                Map.of("org", UserAttributeType.STRING), "cannot be applied to a variable");
    }

    @Test
    @DisplayName("rejects a subquery")
    void rejectsSubquery() {
        assertInvalid("tenant_id IN (SELECT id FROM other)", Map.of("tenant_id", "VARCHAR"),
                Map.of(), "IN requires a literal list");
    }

    @Test
    @DisplayName("rejects a function call")
    void rejectsFunctionCall() {
        assertInvalid("lower(name) = 'a'", Map.of("name", "VARCHAR"), Map.of(),
                "operand must be");
    }

    @Test
    @DisplayName("rejects arithmetic expressions")
    void rejectsArithmeticExpression() {
        assertInvalid("amount + 1 > 10", Map.of("amount", "INT"), Map.of(),
                "operand must be");
    }

    @Test
    @DisplayName("rejects a non-literal IN list")
    void rejectsNonLiteralInList() {
        assertInvalid("region IN (_attr.regions)", Map.of("region", "VARCHAR"),
                Map.of("regions", UserAttributeType.STRING), "only literals");
    }

    @Test
    @DisplayName("rejects LIKE ESCAPE")
    void rejectsLikeEscape() {
        assertInvalid("name LIKE 'a%' ESCAPE '\\\\'", Map.of("name", "VARCHAR"), Map.of(),
                "ESCAPE");
    }

    @Test
    @DisplayName("rejects a bare column as the predicate")
    void rejectsBareColumn() {
        assertInvalid("tenant_id", Map.of("tenant_id", "VARCHAR"), Map.of(),
                "boolean condition");
    }

    @Test
    @DisplayName("warns when an attribute type does not match the column type")
    void warnsOnTypeMismatch() {
        var result = engine.validate(
                "tenant_id = _attr.org",
                Map.of("tenant_id", "BIGINT"),
                Map.of("org", UserAttributeType.STRING));

        assertThat(result.warnings())
                .anyMatch(warning -> warning.contains("org") && warning.contains("BIGINT"));
    }

    @Test
    @DisplayName("does not warn when the attribute type matches the column type")
    void doesNotWarnOnCompatibleTypes() {
        var result = engine.validate(
                "level >= _attr.level",
                Map.of("level", "INT"),
                Map.of("level", UserAttributeType.NUMBER));

        assertThat(result.warnings()).isEmpty();
    }

    @Test
    @DisplayName("renders a string attribute as a quoted literal")
    void rendersStringAttribute() {
        assertThat(engine.render("tenant_id = _attr.org",
                Map.of("org", attribute("org", UserAttributeType.STRING, "acme")),
                Map.of(), DbType.MYSQL)).isEqualTo("tenant_id = 'acme'");
    }

    @Test
    @DisplayName("escapes single quotes in attribute values")
    void escapesSingleQuotes() {
        assertThat(engine.render("tenant_id = _attr.org",
                Map.of("org", attribute("org", UserAttributeType.STRING, "O'Reilly")),
                Map.of(), DbType.MYSQL)).isEqualTo("tenant_id = 'O''Reilly'");
    }

    @Test
    @DisplayName("escapes backslashes for MySQL but not for PostgreSQL")
    void escapesBackslashesByDialect() {
        String value = "a\\b";
        assertThat(engine.render("tenant_id = _attr.org",
                Map.of("org", attribute("org", UserAttributeType.STRING, value)),
                Map.of(), DbType.MYSQL)).isEqualTo("tenant_id = 'a\\\\b'");
        assertThat(engine.render("tenant_id = _attr.org",
                Map.of("org", attribute("org", UserAttributeType.STRING, value)),
                Map.of(), DbType.POSTGRESQL)).isEqualTo("tenant_id = 'a\\b'");
    }

    @Test
    @DisplayName("rejects control characters in attribute values")
    void rejectsControlCharacters() {
        assertThatThrownBy(() -> engine.render("tenant_id = _attr.org",
                Map.of("org", attribute("org", UserAttributeType.STRING, "a" + (char) 0 + "b")),
                Map.of(), DbType.MYSQL))
                .isInstanceOf(DatiException.class)
                .satisfies(error -> assertThat(((DatiException) error).getCode())
                        .isEqualTo(ErrorCode.ROW_POLICY_INVALID));
    }

    @Test
    @DisplayName("renders a missing attribute as NULL")
    void rendersMissingAttributeAsNull() {
        assertThat(engine.render("tenant_id = _attr.org",
                Map.of("org", attribute("org", UserAttributeType.STRING, null)),
                Map.of(), DbType.MYSQL)).isEqualTo("tenant_id = NULL");
    }

    @Test
    @DisplayName("renders numeric and boolean attributes without quotes")
    void rendersNumericAndBooleanAttributes() {
        assertThat(engine.render("level >= _attr.level",
                Map.of("level", attribute("level", UserAttributeType.NUMBER, "3.5")),
                Map.of(), DbType.POSTGRESQL)).isEqualTo("level >= 3.5");

        assertThat(engine.render("flag = _attr.flag",
                Map.of("flag", attribute("flag", UserAttributeType.BOOLEAN, "true")),
                Map.of(), DbType.POSTGRESQL)).isEqualTo("flag = TRUE");
    }

    @Test
    @DisplayName("renders malformed typed values as NULL")
    void rendersMalformedTypedValuesAsNull() {
        assertThat(engine.render("level >= _attr.level",
                Map.of("level", attribute("level", UserAttributeType.NUMBER, "abc")),
                Map.of(), DbType.POSTGRESQL)).isEqualTo("level >= NULL");

        assertThat(engine.render("flag = _attr.flag",
                Map.of("flag", attribute("flag", UserAttributeType.BOOLEAN, "yes")),
                Map.of(), DbType.POSTGRESQL)).isEqualTo("flag = NULL");
    }

    @Test
    @DisplayName("renders user and system variables")
    void rendersUserAndSystemVariables() {
        assertThat(engine.render("owner_id = _user.id",
                Map.of(), Map.of("_user.id", "u-1"), DbType.MYSQL))
                .isEqualTo("owner_id = 'u-1'");
        assertThat(engine.render("created_at >= _date",
                Map.of(), Map.of("_date", "2026-10-01"), DbType.MYSQL))
                .isEqualTo("created_at >= '2026-10-01'");
    }

    @Test
    @DisplayName("leaves ordinary predicates untouched")
    void leavesOrdinaryPredicatesUntouched() {
        assertThat(engine.render("status = 'published'", Map.of(), Map.of(), DbType.MYSQL))
                .isEqualTo("status = 'published'");
        assertThat(engine.render("region IN ('cn', 'sg')", Map.of(), Map.of(), DbType.MYSQL))
                .isEqualTo("region IN ('cn', 'sg')");
    }

    private void assertInvalid(String predicate, Map<String, String> columns,
                               Map<String, UserAttributeType> attributes, String messagePart) {
        assertThatThrownBy(() -> engine.validate(predicate, columns, attributes))
                .isInstanceOf(DatiException.class)
                .satisfies(error -> assertThat(((DatiException) error).getCode())
                        .isEqualTo(ErrorCode.ROW_POLICY_INVALID))
                .hasMessageContaining(messagePart);
    }

    private static UserAttributeState attribute(String key, UserAttributeType type, String value) {
        UserAttributeDef definition = new UserAttributeDef();
        definition.setKey(key);
        definition.setDisplayName(key);
        definition.setType(type);
        return new UserAttributeState(definition, value);
    }
}
