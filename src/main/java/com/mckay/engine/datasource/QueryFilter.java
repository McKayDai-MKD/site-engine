package com.mckay.engine.datasource;

public record QueryFilter(
    String field,
    String operator,
    FilterValueSource valueSource,
    String literalValue,
    String variableExpression,
    String queryStringKey
) {
    public QueryFilter(String field, String operator, String literalValue) {
        this(field, operator, FilterValueSource.LITERAL, literalValue, null, null);
    }
}
