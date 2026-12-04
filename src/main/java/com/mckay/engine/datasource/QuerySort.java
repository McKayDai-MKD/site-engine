package com.mckay.engine.datasource;

public record QuerySort(String field, String direction) {
    public QuerySort(String field) { this(field, "asc"); }
}
