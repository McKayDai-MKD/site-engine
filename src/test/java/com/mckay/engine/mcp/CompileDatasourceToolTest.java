package com.mckay.engine.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mckay.engine.datasource.CollectionRegistry;
import com.mckay.engine.datasource.StrapiQueryBuilder;
import com.mckay.engine.datasource.StructuredDataSourceParser;
import com.mckay.engine.mcp.tools.CompileDatasourceTool;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** site_compile_datasource：有效数据源 → queryUrl；非法（未知集合/坏操作符）→ error。 */
class CompileDatasourceToolTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final CollectionRegistry registry = new CollectionRegistry(Map.of(
        "product", "products", "page", "pages"));
    private final CompileDatasourceTool tool = new CompileDatasourceTool(
        new StructuredDataSourceParser(), new StrapiQueryBuilder(registry));

    @Test void validDatasourceReturnsQueryUrl() {
        ObjectNode ds = mapper.createObjectNode();
        ds.put("sourceType", "COLLECTION");
        ds.put("collectionName", "product");
        ds.set("fields", mapper.createArrayNode().add(mapper.createObjectNode().put("fieldName", "name")));

        ObjectNode args = mapper.createObjectNode();
        args.set("datasource", ds);
        args.put("locale", "en");

        JsonNode result = tool.call(args);
        assertEquals("ok", result.path("status").asText());
        assertTrue(result.path("queryUrl").asText().startsWith("/api/products?"));
        assertTrue(result.path("queryUrl").asText().contains("fields[0]=name"));
    }

    @Test void singletonSlugDatasourceReturnsSlugFilterUrl() {
        ObjectNode ds = mapper.createObjectNode();
        ds.put("sourceType", "SINGLE_OBJECT");
        ds.put("collectionName", "product");
        ds.put("currentObjectId", "hydraulic-hose");
        ds.put("currentObjectIsSlug", true);

        ObjectNode args = mapper.createObjectNode();
        args.set("datasource", ds);

        JsonNode result = tool.call(args);
        assertEquals("ok", result.path("status").asText());
        assertTrue(result.path("queryUrl").asText().contains("filters[slug][$eq]"));
    }

    @Test void unknownCollectionReturnsError() {
        ObjectNode ds = mapper.createObjectNode();
        ds.put("sourceType", "COLLECTION");
        ds.put("collectionName", "nonexistent"); // 不在 registry → error

        ObjectNode args = mapper.createObjectNode();
        args.set("datasource", ds);

        JsonNode result = tool.call(args);
        assertEquals("error", result.path("status").asText());
        assertTrue(result.path("error").asText().contains("nonexistent"));
    }

    @Test void badOperatorReturnsError() {
        ObjectNode filter = mapper.createObjectNode();
        filter.put("field", "name");
        filter.put("operator", "bogus");
        filter.put("valueSource", "LITERAL");
        filter.put("literalValue", "x");

        ObjectNode ds = mapper.createObjectNode();
        ds.put("sourceType", "COLLECTION");
        ds.put("collectionName", "product");
        ds.set("filters", mapper.createArrayNode().add(filter));

        ObjectNode args = mapper.createObjectNode();
        args.set("datasource", ds);

        JsonNode result = tool.call(args);
        assertEquals("error", result.path("status").asText());
        assertTrue(result.path("error").asText().contains("operator"));
    }
}