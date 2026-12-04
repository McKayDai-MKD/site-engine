package com.mckay.engine.datasource;

public record DataSourceField(String fieldName, String alias, boolean isRelation) {
    public DataSourceField(String fieldName) { this(fieldName, null, false); }

    public DataSourceField(String fieldName, String alias) { this(fieldName, alias, false); }
}