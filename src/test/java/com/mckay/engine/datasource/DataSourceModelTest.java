package com.mckay.engine.datasource;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DataSourceModelTest {
    @Test void dataSourceConvenienceConstructorDefaultsToCollection() {
        DataSource ds = new DataSource("products");
        assertEquals(SourceType.COLLECTION, ds.sourceType());
        assertEquals("products", ds.collectionName());
        assertTrue(ds.fields().isEmpty());
    }

    @Test void queryFilterLiteralConvenienceConstructor() {
        QueryFilter f = new QueryFilter("category", "eq", "fittings");
        assertEquals(FilterValueSource.LITERAL, f.valueSource());
        assertEquals("fittings", f.literalValue());
    }

    @Test void querySortDefaultsToAscending() {
        assertEquals("asc", new QuerySort("createdAt").direction());
    }

    @Test void filterValueSourceHasAllThree() {
        assertEquals(3, FilterValueSource.values().length);
    }

    @Test void dataSourceHoldsAllFields() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "news",
            List.of(new DataSourceField("Title"), new DataSourceField("Cover", "cover")),
            List.of(new QueryFilter("Type", "eq", "News")),
            List.of(new QuerySort("createdAt", "desc")),
            new QueryPagination(null, 3),
            "news", null);
        assertEquals(2, ds.fields().size());
        assertEquals("cover", ds.fields().get(1).alias());
        assertEquals("News", ds.filters().get(0).literalValue());
        assertEquals("desc", ds.sort().get(0).direction());
        assertEquals(3, ds.pagination().limit());
        assertEquals("news", ds.referenceIdentitySymbol());
    }

    @Test
    void paginationSupportsPageBasedAndExpressions() {
        QueryPagination pg = new QueryPagination(null, null, 2, 12, true, "${randomStart}", null);
        assertEquals(2, pg.page());
        assertEquals(12, pg.pageSize());
        assertEquals(Boolean.TRUE, pg.withCount());
        assertEquals("${randomStart}", pg.startExpression());
        assertNull(pg.pageExpression());
    }

    @Test
    void sourceTypeSupportsMakeRandom() {
        assertEquals(SourceType.MAKE_RANDOM, SourceType.valueOf("MAKE_RANDOM"));
    }

    @Test
    void makeRandomFactoryProducesCorrectShape() {
        DataSource ds = DataSource.makeRandom("randomStart");
        assertEquals(SourceType.MAKE_RANDOM, ds.sourceType());
        assertNull(ds.collectionName());
        assertTrue(ds.fields().isEmpty());
        assertTrue(ds.filters().isEmpty());
        assertTrue(ds.sort().isEmpty());
        assertNull(ds.pagination());
        assertEquals("randomStart", ds.referenceIdentitySymbol());
        assertNull(ds.currentObjectId());
    }

    @Test
    void twoArgConvenienceCtorNullFillsNewFields() {
        QueryPagination pg = new QueryPagination(0, 3);
        assertEquals(0, pg.start());
        assertEquals(3, pg.limit());
        assertNull(pg.page());
        assertNull(pg.pageSize());
        assertNull(pg.withCount());
        assertNull(pg.startExpression());
        assertNull(pg.pageExpression());
    }

    @Test
    void dataSourceFieldDefaultsToScalar() {
        // DataSourceField 默认 isRelation=false（scalar 字段 → fields[i]）。
        DataSourceField f = new DataSourceField("name");
        assertFalse(f.isRelation());
    }

    @Test
    void dataSourceFieldSupportsRelationMark() {
        // relation/media 字段标注 isRelation=true → populate[i]。
        DataSourceField f = new DataSourceField("cover", "coverAlias", true);
        assertTrue(f.isRelation());
    }

    @Test
    void currentObjectIsSlugDefaultsToFalse() {
        // 8 参构造（现有）→ currentObjectIsSlug 默认 false（documentId 模式向后兼容）。
        DataSource ds = new DataSource(SourceType.SINGLE_OBJECT, "product",
            List.of(), List.of(), List.of(), null, "current", "FIXED123");
        assertFalse(ds.currentObjectIsSlug());
    }

    @Test
    void nineArgCtorSetsCurrentObjectIsSlug() {
        // 9 参构造显式声明详情标识来源（slug 模式）。
        DataSource ds = new DataSource(SourceType.SINGLE_OBJECT, "product",
            List.of(), List.of(), List.of(), null, "current", "${slug}", true);
        assertTrue(ds.currentObjectIsSlug());
    }

    @Test
    void backwardCompatCtorNullFillsNewFields() {
        // 8 参构造（现有）→ 新字段默认空/空：variableAssignments 空列表、type/makeRandom 为 null。
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(), List.of(), List.of(), null, "products", null);
        assertTrue(ds.variableAssignments().isEmpty());
        assertNull(ds.referenceIdentitySymbolType());
        assertNull(ds.makeRandom());
    }

    @Test
    void twelveArgCtorSetsInnerAttributeFields() {
        // 12 参全量构造：VariableAssignments / ReferenceIdentitySymbolType / MakeRandom(TotalSymbol,DiffNumber)。
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(), List.of(), List.of(), null, "products", null, false,
            List.of(new VariableAssignment("cat", "product.Category"), new VariableAssignment("n", "5")),
            "SingleObject", new MakeRandomSpec(50, 10));
        assertEquals(2, ds.variableAssignments().size());
        assertEquals("product.Category", ds.variableAssignments().get(0).valueExpression());
        assertEquals("SingleObject", ds.referenceIdentitySymbolType());
        assertEquals(Integer.valueOf(50), ds.makeRandom().totalSymbol());
        assertEquals(Integer.valueOf(10), ds.makeRandom().diffNumber());
    }

    @Test
    void makeRandomFactoryWithSpecCarriesBoundedRange() {
        // 带 MakeRandomSpec 的工厂：totalSymbol+differential 传入 record。
        DataSource ds = DataSource.makeRandom("randomStart", new MakeRandomSpec(50, 10));
        assertEquals(SourceType.MAKE_RANDOM, ds.sourceType());
        assertEquals("randomStart", ds.referenceIdentitySymbol());
        assertEquals(Integer.valueOf(50), ds.makeRandom().totalSymbol());
        assertEquals(Integer.valueOf(10), ds.makeRandom().diffNumber());
    }
}
