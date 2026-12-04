package com.mckay.engine.datasource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StructuredDataSourceParserTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final StructuredDataSourceParser parser = new StructuredDataSourceParser();

    @Test
    void parsesBasicCollectionWithFields() throws Exception {
        JsonNode node = mapper.readTree(
            "{\"id\":2,\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\","
            + "\"fields\":[{\"id\":9,\"fieldName\":\"name\",\"alias\":null}],"
            + "\"filters\":[],\"sort\":[],\"pagination\":null,"
            + "\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}");
        DataSource ds = parser.parse(node);
        assertEquals(SourceType.COLLECTION, ds.sourceType());
        assertEquals("product", ds.collectionName());
        assertEquals(1, ds.fields().size());
        assertEquals("name", ds.fields().get(0).fieldName());
        assertEquals("products", ds.referenceIdentitySymbol());
        assertNull(ds.pagination());
    }

    @Test
    void parsesValueSourceMappings() throws Exception {
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\",\"fields\":[],"
            + "\"filters\":[{\"id\":3,\"field\":\"category\",\"operator\":\"eq\","
            + "\"valueSource\":\"LITERAL\",\"literalValue\":\"fittings\","
            + "\"variableExpression\":null,\"queryStringKey\":null}],"
            + "\"sort\":[],\"pagination\":null,\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}");
        DataSource ds = parser.parse(node);
        assertEquals(1, ds.filters().size());
        QueryFilter f = ds.filters().get(0);
        assertEquals("category", f.field());
        assertEquals("eq", f.operator());
        assertEquals(FilterValueSource.LITERAL, f.valueSource());
        assertEquals("fittings", f.literalValue());
    }

    @Test
    void parsesPaginationAllFields() throws Exception {
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\",\"fields\":[],\"filters\":[],\"sort\":[],"
            + "\"pagination\":{\"id\":5,\"start\":null,\"limit\":10,\"page\":null,\"pageSize\":null,"
            + "\"withCount\":null,\"startExpression\":\"${randomStart}\",\"pageExpression\":null},"
            + "\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}");
        DataSource ds = parser.parse(node);
        assertNotNull(ds.pagination());
        assertEquals(Integer.valueOf(10), ds.pagination().limit());
        assertEquals("${randomStart}", ds.pagination().startExpression());
    }

    @Test
    void parsesMakeRandom() throws Exception {
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"MAKE_RANDOM\",\"collectionName\":null,\"fields\":[],\"filters\":[],\"sort\":[],"
            + "\"pagination\":null,\"referenceIdentitySymbol\":\"randomStart\",\"currentObjectId\":null}");
        DataSource ds = parser.parse(node);
        assertEquals(SourceType.MAKE_RANDOM, ds.sourceType());
        assertEquals("randomStart", ds.referenceIdentitySymbol());
    }

    @Test
    void unknownSourceTypeThrows() throws Exception {
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"BOGUS\",\"collectionName\":\"product\",\"fields\":[],\"filters\":[],\"sort\":[],"
            + "\"pagination\":null,\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}");
        assertThrows(IllegalArgumentException.class, () -> parser.parse(node));
    }

    @Test
    void ignoresStrapiMetadata() throws Exception {
        JsonNode node = mapper.readTree(
            "{\"id\":2,\"documentId\":\"ds1\",\"createdAt\":\"2026-01-01T00:00:00.000Z\",\"__component\":\"tech.data-source\","
            + "\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\",\"fields\":[],\"filters\":[],\"sort\":[],"
            + "\"pagination\":null,\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}");
        DataSource ds = parser.parse(node);
        assertEquals("product", ds.collectionName());
    }

    @Test
    void missingFieldsBecomesEmptyList() throws Exception {
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\",\"referenceIdentitySymbol\":\"products\"}");
        DataSource ds = parser.parse(node);
        assertTrue(ds.fields().isEmpty());
        assertTrue(ds.filters().isEmpty());
        assertTrue(ds.sort().isEmpty());
        assertNull(ds.pagination());
    }

    @Test
    void missingSourceTypeDefaultsToCollection() throws Exception {
        // Strapi 可能省略 null sourceType → 默认 COLLECTION
        JsonNode node = mapper.readTree(
            "{\"collectionName\":\"product\",\"fields\":[],\"filters\":[],\"sort\":[],"
            + "\"pagination\":null,\"referenceIdentitySymbol\":\"products\"}");
        DataSource ds = parser.parse(node);
        assertEquals(SourceType.COLLECTION, ds.sourceType());
    }

    @Test
    void parsesVariableAndQueryStringValueSources() throws Exception {
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\",\"fields\":[],"
            + "\"filters\":["
            + "{\"field\":\"cat\",\"operator\":\"eq\",\"valueSource\":\"FROM_VARIABLE\",\"variableExpression\":\"product.Category\"},"
            + "{\"field\":\"q\",\"operator\":\"eq\",\"valueSource\":\"FROM_QUERY_STRING\",\"queryStringKey\":\"q\"}],"
            + "\"sort\":[],\"pagination\":null,\"referenceIdentitySymbol\":\"products\"}");
        DataSource ds = parser.parse(node);
        assertEquals(2, ds.filters().size());
        assertEquals(FilterValueSource.FROM_VARIABLE, ds.filters().get(0).valueSource());
        assertEquals("product.Category", ds.filters().get(0).variableExpression());
        assertEquals(FilterValueSource.FROM_QUERY_STRING, ds.filters().get(1).valueSource());
        assertEquals("q", ds.filters().get(1).queryStringKey());
    }

    @Test
    void sortDirectionDefaultsToAscWhenAbsent() throws Exception {
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\",\"fields\":[],\"filters\":[],"
            + "\"sort\":[{\"field\":\"createdAt\"}],"
            + "\"pagination\":null,\"referenceIdentitySymbol\":\"products\"}");
        DataSource ds = parser.parse(node);
        assertEquals(1, ds.sort().size());
        assertEquals("createdAt", ds.sort().get(0).field());
        assertEquals("asc", ds.sort().get(0).direction());
    }

    @Test
    void parsesFieldIsRelationFlag() throws Exception {
        // fields[] 含 isRelation=true → DataSourceField.isRelation=true（编译时用 populate[i]）。
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\","
            + "\"fields\":[{\"fieldName\":\"name\",\"alias\":null,\"isRelation\":false},"
            + "{\"fieldName\":\"cover\",\"alias\":null,\"isRelation\":true}],"
            + "\"filters\":[],\"sort\":[],\"pagination\":null,\"referenceIdentitySymbol\":\"products\"}");
        DataSource ds = parser.parse(node);
        assertEquals(2, ds.fields().size());
        assertFalse(ds.fields().get(0).isRelation(), "name 默认 scalar");
        assertTrue(ds.fields().get(1).isRelation(), "cover 标注 relation");
    }

    @Test
    void fieldIsRelationDefaultsFalseWhenAbsent() throws Exception {
        // 缺省 isRelation → false（scalar，向后兼容）。
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\","
            + "\"fields\":[{\"fieldName\":\"name\",\"alias\":null}],"
            + "\"filters\":[],\"sort\":[],\"pagination\":null,\"referenceIdentitySymbol\":\"products\"}");
        DataSource ds = parser.parse(node);
        assertFalse(ds.fields().get(0).isRelation());
    }

    @Test
    void parsesCurrentObjectIsSlugFlag() throws Exception {
        // 业务 slug 声明：currentObjectIsSlug=true → SINGLE_OBJECT 按 slug filter 查。
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"SINGLE_OBJECT\",\"collectionName\":\"product\",\"fields\":[],\"filters\":[],\"sort\":[],"
            + "\"pagination\":null,\"referenceIdentitySymbol\":\"current\",\"currentObjectId\":\"${slug}\","
            + "\"currentObjectIsSlug\":true}");
        DataSource ds = parser.parse(node);
        assertEquals(SourceType.SINGLE_OBJECT, ds.sourceType());
        assertTrue(ds.currentObjectIsSlug(), "currentObjectIsSlug=true 应被解析");
        assertEquals("${slug}", ds.currentObjectId());
    }

    @Test
    void currentObjectIsSlugDefaultsToFalseWhenAbsent() throws Exception {
        // 缺省 currentObjectIsSlug → false（documentId 模式，向后兼容）。
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"SINGLE_OBJECT\",\"collectionName\":\"product\",\"fields\":[],\"filters\":[],\"sort\":[],"
            + "\"pagination\":null,\"referenceIdentitySymbol\":\"current\",\"currentObjectId\":\"FIXED123\"}");
        DataSource ds = parser.parse(node);
        assertFalse(ds.currentObjectIsSlug());
    }

    @Test
    void parsesInnerAttributeFields() throws Exception {
        // VariableAssignments / ReferenceIdentitySymbolType / MakeRandom(TotalSymbol,DiffNumber) 内嵌属性。
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"MAKE_RANDOM\",\"collectionName\":null,\"fields\":[],\"filters\":[],\"sort\":[],"
            + "\"pagination\":null,\"referenceIdentitySymbol\":\"randomStart\","
            + "\"referenceIdentitySymbolType\":\"SingleObject\","
            + "\"variableAssignments\":["
            + "{\"key\":\"cat\",\"valueExpression\":\"product.Category\"},"
            + "{\"key\":\"limit\",\"valueExpression\":\"5\"}],"
            + "\"makeRandom\":{\"totalSymbol\":50,\"diffNumber\":10}}");
        DataSource ds = parser.parse(node);
        assertEquals(SourceType.MAKE_RANDOM, ds.sourceType());
        assertEquals("SingleObject", ds.referenceIdentitySymbolType());
        assertEquals(2, ds.variableAssignments().size());
        assertEquals("cat", ds.variableAssignments().get(0).key());
        assertEquals("product.Category", ds.variableAssignments().get(0).valueExpression());
        assertEquals("5", ds.variableAssignments().get(1).valueExpression());
        assertEquals(Integer.valueOf(50), ds.makeRandom().totalSymbol());
        assertEquals(Integer.valueOf(10), ds.makeRandom().diffNumber());
    }

    @Test
    void innerAttributeFieldsDefaultWhenAbsent() throws Exception {
        // 缺省内嵌属性 → 空列表 / null（向后兼容）。
        JsonNode node = mapper.readTree(
            "{\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\",\"fields\":[],\"filters\":[],\"sort\":[],"
            + "\"pagination\":null,\"referenceIdentitySymbol\":\"products\"}");
        DataSource ds = parser.parse(node);
        assertTrue(ds.variableAssignments().isEmpty());
        assertNull(ds.referenceIdentitySymbolType());
        assertNull(ds.makeRandom());
    }
}
