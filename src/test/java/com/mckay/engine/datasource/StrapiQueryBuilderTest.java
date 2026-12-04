package com.mckay.engine.datasource;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class StrapiQueryBuilderTest {
    private final CollectionRegistry registry = new CollectionRegistry(Map.of(
        "product", "products", "news-center", "news-centers"));
    private final StrapiQueryBuilder builder = new StrapiQueryBuilder(registry);

    @Test void buildsSimpleCollectionQuery() {
        DataSource ds = new DataSource("product");
        assertEquals("/api/products?locale=en", builder.build(ds, "en"));
    }

    @Test void buildsQueryWithFieldsFiltersSortPagination() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "news-center",
            List.of(new DataSourceField("Title"), new DataSourceField("Cover")),
            List.of(new QueryFilter("Type", "eq", "News")),
            List.of(new QuerySort("createdAt", "desc")),
            new QueryPagination(0, 3),
            "news", null);
        String q = builder.build(ds, "zh-CN");
        assertTrue(q.startsWith("/api/news-centers?"));
        assertTrue(q.contains("locale=zh-CN"));
        assertTrue(q.contains("fields[0]=Title"));
        assertTrue(q.contains("fields[1]=Cover"));
        assertTrue(q.contains("filters[Type][$eq]=News"));
        assertTrue(q.contains("sort[0]=createdAt:desc"));
        assertTrue(q.contains("pagination[limit]=3"));
        assertTrue(q.contains("pagination[start]=0"));
    }

    @Test void urlEncodesLiteralFilterValue() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(), List.of(new QueryFilter("category", "eq", "Hydraulic Hose")), List.of(), null, null, null);
        assertTrue(builder.build(ds, "en").contains("filters[category][$eq]=Hydraulic%20Hose"));
    }

    @Test void noLocaleWhenNull() {
        DataSource ds = new DataSource("product");
        assertEquals("/api/products", builder.build(ds, null));
    }

    @Test void invalidOperatorThrows() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(), List.of(new QueryFilter("category", "eqq", "x")), List.of(), null, null, null);
        assertThrows(IllegalArgumentException.class, () -> builder.build(ds, "en"));
    }

    @Test void buildsSingleObjectQuery() {
        DataSource ds = new DataSource(SourceType.SINGLE_OBJECT, "product",
            List.of(), List.of(), List.of(), null, "product", "abc123");
        assertEquals("/api/products/abc123?locale=en", builder.build(ds, "en"));
    }

    @Test void singleObjectWithEmptyIdThrows() {
        // 审查 Important#3: SINGLE_OBJECT 但 id 空/null 时不得静默退回 collection 分支
        DataSource ds = new DataSource(SourceType.SINGLE_OBJECT, "product",
            List.of(), List.of(), List.of(), null, "product", "");
        assertThrows(IllegalArgumentException.class, () -> builder.build(ds, "en"));
    }

    @Test void invalidSortDirectionThrows() {
        // 审查 Important#1: 排序方向必须是 asc/desc
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(), List.of(), List.of(new QuerySort("createdAt", "decs")), null, null, null);
        assertThrows(IllegalArgumentException.class, () -> builder.build(ds, "en"));
    }

    @Test void nonLiteralFilterThrows() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(),
            List.of(new QueryFilter("category", "eq", FilterValueSource.FROM_VARIABLE, null, "product.Category", null)),
            List.of(), null, null, null);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> builder.build(ds, "en"));
        assertTrue(e.getMessage().contains("Non-literal filter"));
    }

    @Test void unknownCollectionThrows() {
        DataSource ds = new DataSource("ghost");
        assertThrows(IllegalArgumentException.class, () -> builder.build(ds, "en"));
    }

    @Test void fieldNameIsUrlEncoded() {
        // 审查 Important#2: 字段名(raw config 输入)须编码，防 & = [ ] 破坏查询结构
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(new DataSourceField("name&part")), List.of(), List.of(), null, null, null);
        String q = builder.build(ds, "en");
        assertTrue(q.contains("fields[0]=name%26part"));
    }

    @Test void inOperatorExpandsToArray() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(), List.of(new QueryFilter("category", "in", "fittings,hoses")), List.of(), null, null, null);
        String q = builder.build(ds, "en");
        assertTrue(q.contains("filters[category][$in][0]=fittings"));
        assertTrue(q.contains("filters[category][$in][1]=hoses"));
    }

    @Test void siteScopingAppendedOnlyForSiteScopedCollections() {
        // 默认注册表无 site-scoped 集合（交付模式/引擎自有 Strapi）→ 不注入 site=
        DataSource ds = new DataSource("product");
        assertFalse(builder.build(ds, "en", "myk-site").contains("site="),
            "非 site-scoped 集合不应注入 site=，实际: " + builder.build(ds, "en", "myk-site"));

        // 注册为 site-scoped 的集合（共享 Strapi 场景）→ 注入 site=
        CollectionRegistry scopedRegistry = new CollectionRegistry(
            Map.of("product", "products", "news-center", "news-centers"), Set.of("news-center"));
        StrapiQueryBuilder scopedBuilder = new StrapiQueryBuilder(scopedRegistry);
        DataSource newsDs = new DataSource("news-center");
        assertTrue(scopedBuilder.build(newsDs, "en", "myk-site").contains("site=myk-site"));
        assertFalse(scopedBuilder.build(newsDs, "en").contains("site="));
    }

    @Test void singleObjectDocumentIdIsEncoded() {
        DataSource ds = new DataSource(SourceType.SINGLE_OBJECT, "product",
            List.of(), List.of(), List.of(), null, "product", "abc/123");
        assertTrue(builder.build(ds, "en").contains("/abc%2F123"));
    }

    @Test void relationFieldsUsePopulateNotFieldsList() {
        // relation/media 字段（isRelation=true）→ populate[i]=field；scalar → fields[i]=field。
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(new DataSourceField("name", null, false), new DataSourceField("cover", null, true)),
            List.of(), List.of(), null, null, null);
        String q = builder.build(ds, "en");
        assertTrue(q.contains("fields[0]=name"), "scalar 字段应 fields[i]，实际: " + q);
        assertTrue(q.contains("populate[1]=cover"), "relation 字段应 populate[i]，实际: " + q);
        assertFalse(q.contains("fields[1]=cover"), "relation 字段不应进 fields，实际: " + q);
    }

    @Test void singleObjectSlugModeUsesSlugFilterNotIdPath() {
        // 业务 slug 模式（currentObjectIsSlug=true）→ 按 filters[slug][$eq] 查，而非 /{id}。
        DataSource ds = new DataSource(SourceType.SINGLE_OBJECT, "product",
            List.of(), List.of(), List.of(), null, "product", "star-fittings", true);
        String q = builder.build(ds, "en");
        assertTrue(q.contains("filters[slug][$eq]=star-fittings"),
            "slug 模式应按 filters[slug][$eq] 查，实际: " + q);
        assertFalse(q.contains("/star-fittings"),
            "slug 模式不应 append /{slug}，实际: " + q);
    }

    @Test void singleObjectDocumentIdModeUsesIdPath() {
        // documentId 模式（currentObjectIsSlug=false，默认）→ append /{id}。
        DataSource ds = new DataSource(SourceType.SINGLE_OBJECT, "product",
            List.of(), List.of(), List.of(), null, "product", "doc-abc", false);
        String q = builder.build(ds, "en");
        assertTrue(q.contains("/doc-abc"), "documentId 模式应 append /{id}，实际: " + q);
        assertFalse(q.contains("filters[slug]"), "documentId 模式不应有 slug filter，实际: " + q);
    }

    @Test
    void populateStarOutputsWildcard() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "news-center",
            List.of(new DataSourceField("*")), List.of(), List.of(), null, null, null);
        String q = builder.build(ds, "en", "myk-site");
        assertTrue(q.contains("populate=*"), "通配 populate 应输出 populate=*，实际: " + q);
    }

    @Test
    void pageBasedPaginationOutputsPagePageSize() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "news-center",
            List.of(), List.of(), List.of(), new QueryPagination(null, null, 1, 3, false, null, null), null, null);
        String q = builder.build(ds, "en", null);
        assertTrue(q.contains("pagination[page]=1"), "page-based 应输出 pagination[page]，实际: " + q);
        assertTrue(q.contains("pagination[pageSize]=3"));
        assertTrue(q.contains("pagination[withCount]=0"));
    }

    @Test
    void unresolvedExpressionThrows() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "news-center",
            List.of(), List.of(), List.of(),
            new QueryPagination(null, null, null, null, null, "${randomStart}", null), null, null);
        assertThrows(IllegalArgumentException.class, () -> builder.build(ds, "en", null));
    }

    @Test
    void unresolvedPageExpressionThrows() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "news-center",
            List.of(), List.of(), List.of(),
            new QueryPagination(null, null, null, null, null, null, "${page:1}"), null, null);
        assertThrows(IllegalArgumentException.class, () -> builder.build(ds, "en", null));
    }

    @Test
    void pageBasedPaginationWithCountTrueOutputsOne() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "news-center",
            List.of(), List.of(), List.of(), new QueryPagination(null, null, 1, 3, true, null, null), null, null);
        String q = builder.build(ds, "en", null);
        assertTrue(q.contains("pagination[withCount]=1"));
    }

    @Test
    void mixedPaginationStylesThrow() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "news-center",
            List.of(), List.of(), List.of(),
            new QueryPagination(0, 3, 1, 3, null, null, null), null, null);
        assertThrows(IllegalArgumentException.class, () -> builder.build(ds, "en", null));
    }
}
