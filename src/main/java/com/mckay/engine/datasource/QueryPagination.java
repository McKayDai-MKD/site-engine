package com.mckay.engine.datasource;

/** 分页参数：offset-based(start/limit) 与 page-based(page/pageSize) 二选一；startExpression/pageExpression 变量化优先。 */
public record QueryPagination(
    Integer start, Integer limit,
    Integer page, Integer pageSize,
    Boolean withCount,
    String startExpression,   // FROM_VARIABLE 表达式（如 ${randomStart}），非 null 时优先
    String pageExpression     // FROM_QUERY_STRING 表达式（如 ${page:1}），非 null 时优先
) {
    public QueryPagination(Integer start, Integer limit) {
        this(start, limit, null, null, null, null, null);
    }
}
