package com.mckay.engine.datasource;

import java.util.List;

public record DataSource(
    SourceType sourceType,
    String collectionName,
    List<DataSourceField> fields,
    List<QueryFilter> filters,
    List<QuerySort> sort,
    QueryPagination pagination,
    String referenceIdentitySymbol,
    String currentObjectId,
    boolean currentObjectIsSlug,
    List<VariableAssignment> variableAssignments,
    String referenceIdentitySymbolType,
    MakeRandomSpec makeRandom
) {
    /** 9 参便捷构造：内嵌属性（variableAssignments 空列表 / type 与 makeRandom null），向后兼容。 */
    public DataSource(SourceType sourceType, String collectionName, List<DataSourceField> fields,
                      List<QueryFilter> filters, List<QuerySort> sort, QueryPagination pagination,
                      String referenceIdentitySymbol, String currentObjectId, boolean currentObjectIsSlug) {
        this(sourceType, collectionName, fields, filters, sort, pagination, referenceIdentitySymbol,
            currentObjectId, currentObjectIsSlug, List.of(), null, null);
    }

    /** 8 参便捷构造：currentObjectIsSlug 默认 false（documentId 模式，向后兼容）。 */
    public DataSource(SourceType sourceType, String collectionName, List<DataSourceField> fields,
                      List<QueryFilter> filters, List<QuerySort> sort, QueryPagination pagination,
                      String referenceIdentitySymbol, String currentObjectId) {
        this(sourceType, collectionName, fields, filters, sort, pagination, referenceIdentitySymbol,
            currentObjectId, false);
    }

    public DataSource(String collectionName) {
        this(SourceType.COLLECTION, collectionName, List.of(), List.of(), List.of(), null, null, null, false);
    }

    /** 带 MakeRandomSpec 的工厂：生成有界随机数（totalSymbol..totalSymbol+diffNumber）绑定到 symbol。 */
    public static DataSource makeRandom(String referenceIdentitySymbol, MakeRandomSpec makeRandom) {
        return new DataSource(SourceType.MAKE_RANDOM, null, List.of(), List.of(), List.of(), null,
            referenceIdentitySymbol, null, false, List.of(), null, makeRandom);
    }

    /** MakeRandom 数据源：生成 [0,100] 随机数绑定到 symbol，无查询。 */
    public static DataSource makeRandom(String referenceIdentitySymbol) {
        return makeRandom(referenceIdentitySymbol, null);
    }
}