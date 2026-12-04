package com.mckay.engine.datasource;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LegacyDataSourceParserTest {
    private final CollectionRegistry registry = new CollectionRegistry(Map.of(
        "news-center", "news-centers",
        "material-center", "material-centers",
        "image-gallery", "image-galleries"));
    private final LegacyDataSourceParser parser = new LegacyDataSourceParser(registry);

    @Test
    void parsesSimplePopulateStarUrl() {
        DataSource ds = parser.parse("/api/material-centers?populate=*&locale=zh-CN");
        assertEquals(SourceType.COLLECTION, ds.sourceType());
        assertEquals("material-center", ds.collectionName());
        assertEquals(List.of(new DataSourceField("*")), ds.fields());
        assertNull(ds.pagination());
    }

    @Test
    void parsesFullFilterSortPaginationUrl() {
        DataSource ds = parser.parse("/api/news-centers?filters[Type][$eq]=News&populate=*&sort[0]=createdAt:desc&pagination[page]=1&pagination[pageSize]=3&pagination[withCount]=false&locale=en");
        assertEquals("news-center", ds.collectionName());
        assertEquals(List.of(new DataSourceField("*")), ds.fields());
        assertEquals(1, ds.filters().size());
        assertEquals("Type", ds.filters().get(0).field());
        assertEquals("eq", ds.filters().get(0).operator());
        assertEquals(FilterValueSource.LITERAL, ds.filters().get(0).valueSource());
        assertEquals("News", ds.filters().get(0).literalValue());
        assertEquals(1, ds.sort().size());
        assertEquals("createdAt", ds.sort().get(0).field());
        assertEquals("desc", ds.sort().get(0).direction());
        assertEquals(Integer.valueOf(1), ds.pagination().page());
        assertEquals(Integer.valueOf(3), ds.pagination().pageSize());
        assertEquals(Boolean.FALSE, ds.pagination().withCount());
    }

    @Test
    void parsesVariableFilterAsFromQueryString() {
        DataSource ds = parser.parse("/api/news-centers?locale=en&filters[documentId][$eq]=${id}");
        assertEquals(1, ds.filters().size());
        QueryFilter f = ds.filters().get(0);
        assertEquals(FilterValueSource.FROM_QUERY_STRING, f.valueSource());
        assertEquals("id", f.queryStringKey());
    }

    @Test
    void parsesArrayIndexFilterAsFolded() {
        DataSource ds = parser.parse("/api/image-galleries?filters[Category][$eq][0]=Device&locale=en");
        assertEquals(1, ds.filters().size());
        assertEquals("Category", ds.filters().get(0).field());
        assertEquals("Device", ds.filters().get(0).literalValue());
    }

    @Test
    void parsesPaginationExpressionAsFromVariable() {
        DataSource ds = parser.parse("/api/news-centers?pagination[start]=${randomStart}&pagination[limit]=10&locale=en");
        assertEquals("${randomStart}", ds.pagination().startExpression());
        assertEquals(Integer.valueOf(10), ds.pagination().limit());
    }

    @Test
    void unknownCollectionThrows() {
        assertThrows(IllegalArgumentException.class, () -> parser.parse("/api/unknowns?populate=*"));
    }

    @Test
    void unknownParamIgnoredWithWarn() {
        DataSource ds = parser.parse("/api/material-centers?populate=*&futureParam=x&locale=en");
        assertEquals("material-center", ds.collectionName());
    }

    @Test
    void parsesExplicitPopulateIndex() {
        DataSource ds = parser.parse("/api/news-centers?populate[0]=Cover&locale=en");
        assertEquals(List.of(new DataSourceField("Cover")), ds.fields());
    }

    @Test
    void parsesVariableFilterWithDefault() {
        DataSource ds = parser.parse("/api/news-centers?filters[Category][$eq]=${cat:fittings}&locale=en");
        QueryFilter f = ds.filters().get(0);
        assertEquals(FilterValueSource.FROM_QUERY_STRING, f.valueSource());
        assertEquals("cat", f.queryStringKey());
        assertEquals("fittings", f.literalValue()); // 默认值存 literalValue
    }

    @Test
    void sortWithoutDirectionDefaultsToAsc() {
        DataSource ds = parser.parse("/api/news-centers?sort=createdAt&locale=en");
        assertEquals("asc", ds.sort().get(0).direction());
    }

    @Test
    void malformedFilterKeyWarnsNotCrash() {
        // 不抛未捕获的 StringIndexOutOfBoundsException（返回可用的 DataSource 或清晰异常）
        DataSource ds = parser.parse("/api/news-centers?filters[=x&locale=en");
        assertNotNull(ds);
    }
}
