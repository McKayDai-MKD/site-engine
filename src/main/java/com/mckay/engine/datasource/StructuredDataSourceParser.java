package com.mckay.engine.datasource;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/** 解析 Strapi REST 返回的结构化 dataSource 节点（含 id 元数据）→ DataSource。
 *  与 LegacyDataSourceParser（解析 legacy URL 字符串）对称，显式逐字段读，天然忽略 Strapi 元数据。 */
public class StructuredDataSourceParser {

    /** 解析结构化 dataSource 节点 → DataSource。未知 sourceType 抛 IllegalArgumentException。 */
    public DataSource parse(JsonNode node) {
        SourceType sourceType = parseSourceType(node);
        String collectionName = text(node, "collectionName");
        List<DataSourceField> fields = parseFields(node.path("fields"));
        List<QueryFilter> filters = parseFilters(node.path("filters"));
        List<QuerySort> sorts = parseSorts(node.path("sort"));
        QueryPagination pagination = parsePagination(node.path("pagination"));
        String symbol = text(node, "referenceIdentitySymbol");
        String currentObjectId = text(node, "currentObjectId");
        // 业务 slug 声明：currentObjectIsSlug=true → SINGLE_OBJECT 按 slug filter 查；缺省 false（documentId 模式）。
        Boolean slugFlag = boolOrNull(node, "currentObjectIsSlug");
        boolean currentObjectIsSlug = slugFlag != null && slugFlag;
        // 内嵌属性：VariableAssignments（执行前绑定变量）/ ReferenceIdentitySymbolType（符号类型，信息性）/ MakeRandom 边界。
        List<VariableAssignment> variableAssignments = parseVariableAssignments(node.path("variableAssignments"));
        String referenceIdentitySymbolType = text(node, "referenceIdentitySymbolType");
        MakeRandomSpec makeRandom = parseMakeRandom(node.path("makeRandom"));
        return new DataSource(sourceType, collectionName, fields, filters, sorts, pagination, symbol,
            currentObjectId, currentObjectIsSlug, variableAssignments, referenceIdentitySymbolType, makeRandom);
    }

    private List<VariableAssignment> parseVariableAssignments(JsonNode arr) {
        List<VariableAssignment> list = new ArrayList<>();
        if (arr.isArray()) {
            for (JsonNode va : arr) {
                list.add(new VariableAssignment(text(va, "key"), text(va, "valueExpression")));
            }
        }
        return list;
    }

    private MakeRandomSpec parseMakeRandom(JsonNode mr) {
        if (mr == null || mr.isNull() || mr.isMissingNode()) return null;
        return new MakeRandomSpec(intOrNull(mr, "totalSymbol"), intOrNull(mr, "diffNumber"));
    }

    private SourceType parseSourceType(JsonNode node) {
        String raw = text(node, "sourceType");
        if (raw == null) return SourceType.COLLECTION; // 缺失默认 COLLECTION
        try {
            return SourceType.valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown sourceType: " + raw, e);
        }
    }

    private List<DataSourceField> parseFields(JsonNode arr) {
        List<DataSourceField> list = new ArrayList<>();
        if (arr.isArray()) {
            for (JsonNode f : arr) {
                // isRelation 缺省 false（scalar → fields[i]）；relation/media 字段标注 true → populate[i]。
                Boolean rel = boolOrNull(f, "isRelation");
                list.add(new DataSourceField(text(f, "fieldName"), text(f, "alias"), rel != null && rel));
            }
        }
        return list;
    }

    private List<QueryFilter> parseFilters(JsonNode arr) {
        List<QueryFilter> list = new ArrayList<>();
        if (arr.isArray()) {
            for (JsonNode f : arr) {
                String vs = text(f, "valueSource");
                FilterValueSource valueSource = vs == null ? FilterValueSource.LITERAL : FilterValueSource.valueOf(vs);
                list.add(new QueryFilter(
                    text(f, "field"), text(f, "operator"), valueSource,
                    text(f, "literalValue"), text(f, "variableExpression"), text(f, "queryStringKey")));
            }
        }
        return list;
    }

    private List<QuerySort> parseSorts(JsonNode arr) {
        List<QuerySort> list = new ArrayList<>();
        if (arr.isArray()) {
            for (JsonNode s : arr) {
                String dir = text(s, "direction");
                list.add(new QuerySort(text(s, "field"), dir == null ? "asc" : dir));
            }
        }
        return list;
    }

    private QueryPagination parsePagination(JsonNode pg) {
        if (pg == null || pg.isNull() || pg.isMissingNode()) return null;
        return new QueryPagination(
            intOrNull(pg, "start"), intOrNull(pg, "limit"),
            intOrNull(pg, "page"), intOrNull(pg, "pageSize"),
            boolOrNull(pg, "withCount"),
            text(pg, "startExpression"), text(pg, "pageExpression"));
    }

    private Integer intOrNull(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asInt();
    }

    private Boolean boolOrNull(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asBoolean();
    }

    private String text(JsonNode node, String field) {
        if (node == null) return null;
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }
}
