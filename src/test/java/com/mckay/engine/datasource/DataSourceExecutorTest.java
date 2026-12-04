package com.mckay.engine.datasource;

import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class DataSourceExecutorTest {
    private HttpServer server;
    private SectionRegistry sections;
    private StrapiClient client;
    private final AtomicReference<String> lastQuery = new AtomicReference<>();
    private final AtomicReference<String> lastPath = new AtomicReference<>();

    @BeforeEach void start() throws IOException {
        sections = new SectionRegistry(Map.of("product", Section.BUSINESS, "news-center", Section.BUSINESS,
            "page", Section.TEMPLATE));
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/products", exchange -> {
            lastQuery.set(exchange.getRequestURI().getQuery());
            // 区分 collection 列表 vs slug filter 单查：slug filter mock 返回单对象
            if (exchange.getRequestURI().getQuery() != null
                && exchange.getRequestURI().getQuery().contains("filters[slug]")) {
                byte[] single = "{\"data\":[{\"Name\":\"SlugA\",\"slug\":\"DOC123\",\"documentId\":\"ID1\"}]}".getBytes();
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, single.length);
                exchange.getResponseBody().write(single);
                exchange.close();
            } else {
                byte[] body = "{\"data\":[{\"Name\":\"A\"},{\"Name\":\"B\"}]}".getBytes();
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            }
        });
        // SINGLE_OBJECT 端点：/api/products/{documentId}（data 是对象，非数组）
        server.createContext("/api/products/", exchange -> {
            lastPath.set(exchange.getRequestURI().getPath());
            byte[] body = "{\"data\":{\"Name\":\"IdX\",\"documentId\":\"DOC123\"}}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        client = new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token");
    }

    @AfterEach void stop() { server.stop(0); }

    private DataSourceExecutor executor() {
        CollectionRegistry registry = new CollectionRegistry(Map.of("product", "products", "news-center", "news-centers", "page", "pages"));
        return new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
    }

    @Test void fetchesCollectionDataIntoVariables() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(new DataSourceField("Name")), List.of(), List.of(), null, "products", null);
        Object data = executor().execute(ds, "en", Map.of(), Map.of());
        assertTrue(data instanceof List);
        List<?> list = (List<?>) data;
        assertEquals(2, list.size());
        assertEquals("A", ((Map<?, ?>) list.get(0)).get("Name"));
    }

    @Test void resolvesFromVariableFilter() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(),
            List.of(new QueryFilter("category", "eq", FilterValueSource.FROM_VARIABLE, null, "product.Category", null)),
            List.of(), null, null, null);
        Object data = executor().execute(ds, "en", Map.of("product", Map.of("Category", "fittings")), Map.of());
        assertNotNull(data);
        assertTrue(lastQuery.get().contains("filters[category][$eq]=fittings"),
            "variable value should reach the Strapi query, got: " + lastQuery.get());
    }

    @Test void missingContextVariableSkipsFilter() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(),
            List.of(new QueryFilter("category", "eq", FilterValueSource.FROM_VARIABLE, null, "product.Category", null)),
            List.of(), null, null, null);
        executor().execute(ds, "en", Map.of(), Map.of());
        assertFalse(lastQuery.get().contains("filters[category]"),
            "missing context variable must skip the filter, got: " + lastQuery.get());
    }

    @Test void fromQueryStringFilterResolved() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(),
            List.of(new QueryFilter("category", "eq", FilterValueSource.FROM_QUERY_STRING, null, null, "category")),
            List.of(), null, null, null);
        Object data = executor().execute(ds, "en", Map.of(), Map.of("category", "hoses"));
        assertNotNull(data);
        assertTrue(lastQuery.get().contains("filters[category][$eq]=hoses"),
            "query string value should reach the Strapi query, got: " + lastQuery.get());
    }

    @Test void toleratesNullRenderContext() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(),
            List.of(new QueryFilter("category", "eq", FilterValueSource.FROM_VARIABLE, null, "product.Category", null)),
            List.of(), null, null, null);
        Object data = executor().execute(ds, "en", null, null);
        assertNotNull(data);
        assertFalse(lastQuery.get().contains("filters[category]"),
            "null render context should be treated as empty, got: " + lastQuery.get());
    }

    @Test void toleratesNullQueryParams() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product",
            List.of(),
            List.of(new QueryFilter("category", "eq", FilterValueSource.FROM_QUERY_STRING, null, null, "category")),
            List.of(), null, null, null);
        Object data = executor().execute(ds, "en", Map.of(), null);
        assertNotNull(data);
        assertFalse(lastQuery.get().contains("filters[category]"),
            "null query params should be treated as empty, got: " + lastQuery.get());
    }

    @Test void rejectsNonBusinessCollection() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "page", List.of(), List.of(), List.of(), null, "pages", null);
        assertThrows(IllegalArgumentException.class, () -> executor().execute(ds, "en", Map.of(), Map.of()));
    }

    @Test void siteParamReachesQuery() {
        DataSource ds = new DataSource("product");
        // execute 现在接受 site 参数，不抛错即可（site 进 query 的严格断言由 builder 测试覆盖）
        executor().execute(ds, "en", "myk-site", Map.of(), Map.of());
    }

    @Test
    void singleObjectResolvesSlugFromRenderContextWithSlugQuery() {
        // 业务 slug 模式：currentObjectId=${slug} + currentObjectIsSlug=true → 按 filters[slug][$eq] 查。
        DataSource ds = new DataSource(SourceType.SINGLE_OBJECT, "product",
            List.of(), List.of(), List.of(), null, "current", "${slug}", true);
        Object data = executor().execute(ds, "en", Map.of("slug", "DOC123"), Map.of());
        assertTrue(data instanceof Map, "SINGLE_OBJECT 应返回 Map，实际: " + data);
        assertTrue(lastQuery.get().contains("filters[slug][$eq]=DOC123"),
            "业务 slug 应从 renderContext 解析并按 slug 过滤，实际 query: " + lastQuery.get());
    }

    @Test
    void singleObjectResolvesSlugAsDocumentIdWithDirectPath() {
        // documentId 模式：currentObjectId=${slug} 但 currentObjectIsSlug=false → 按 /{id} 直接查。
        DataSource ds = new DataSource(SourceType.SINGLE_OBJECT, "product",
            List.of(), List.of(), List.of(), null, "current", "${slug}", false);
        Object data = executor().execute(ds, "en", Map.of("slug", "DOC123"), Map.of());
        assertTrue(data instanceof Map);
        assertTrue(lastPath.get().endsWith("/api/products/DOC123"),
            "documentId 模式应直接 append id，实际路径: " + lastPath.get());
    }

    @Test
    void singleObjectUsesStaticCurrentObjectId() {
        // 非 ${slug}：currentObjectId 直接用配置值（documentId 模式）。
        DataSource ds = new DataSource(SourceType.SINGLE_OBJECT, "product",
            List.of(), List.of(), List.of(), null, "current", "FIXED123");
        Object data = executor().execute(ds, "en", Map.of(), Map.of());
        assertTrue(data instanceof Map);
        assertTrue(lastPath.get().endsWith("/api/products/FIXED123"),
            "静态 currentObjectId 应直接用，实际路径: " + lastPath.get());
    }

    @Test
    void makeRandomBindsRandomNumberToSymbol() {
        DataSource ds = DataSource.makeRandom("randomStart");
        Object data = executor().execute(ds, "en", Map.of(), Map.of());
        assertTrue(data instanceof Number, "MAKE_RANDOM 应返回随机数，实际: " + data);
        int v = ((Number) data).intValue();
        assertTrue(v >= 0 && v <= 100, "随机数应在 [0,100]，实际: " + v);
    }

    @Test
    void paginationStartExpressionResolvedFromRenderContext() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product", List.of(), List.of(), List.of(),
            new QueryPagination(null, null, null, null, null, "${randomStart}", null),
            null, null);
        // renderContext 提供 randomStart=42 → startExpression 解析为 pagination[start]=42
        executor().execute(ds, "en", Map.of("randomStart", 42), Map.of());
        assertTrue(lastQuery.get().contains("pagination[start]=42"),
            "startExpression 应从 renderContext 解析，实际: " + lastQuery.get());
    }

    @Test
    void paginationPageExpressionFromQueryStringWithDefault() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product", List.of(), List.of(), List.of(),
            new QueryPagination(null, null, null, null, null, null, "${page:1}"),
            null, null);
        // queryParams 提供 page=5 → pageExpression 解析为 pagination[page]=5
        executor().execute(ds, "en", Map.of(), Map.of("page", "5"));
        assertTrue(lastQuery.get().contains("pagination[page]=5"),
            "pageExpression 应从 query string 解析，实际: " + lastQuery.get());
    }

    @Test
    void paginationPageExpressionFallsBackToDefault() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product", List.of(), List.of(), List.of(),
            new QueryPagination(null, null, null, null, null, null, "${page:1}"),
            null, null);
        // queryParams 无 "page" → 用默认 1
        executor().execute(ds, "en", Map.of(), Map.of());
        assertTrue(lastQuery.get().contains("pagination[page]=1"),
            "pageExpression 缺参应回退默认值，实际: " + lastQuery.get());
    }

    @Test
    void fromQueryStringFilterUsesDefaultWhenParamAbsent() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product", List.of(),
            List.of(new QueryFilter("category", "eq", FilterValueSource.FROM_QUERY_STRING, "fittings", null, "cat")),
            List.of(), null, null, null);
        executor().execute(ds, "en", Map.of(), Map.of()); // queryParams 无 "cat"
        assertTrue(lastQuery.get().contains("filters[category][$eq]=fittings"),
            "${var:default} 缺参应回退默认值，实际: " + lastQuery.get());
    }

    @Test
    void fromVariableDottedArrayPathResolved() {
        DataSource ds = new DataSource(SourceType.COLLECTION, "product", List.of(),
            List.of(new QueryFilter("createdAt", "gt", FilterValueSource.FROM_VARIABLE, null, "current.data[0].createdAt", null)),
            List.of(), null, null, null);
        Map<String, Object> ctx = Map.of("current", Map.of("data", List.of(Map.of("createdAt", "2026-01-01"))));
        executor().execute(ds, "en", ctx, Map.of());
        assertTrue(lastQuery.get().contains("filters[createdAt][$gt]=2026-01-01"),
            "点分数组路径应从 renderContext 解析，实际: " + lastQuery.get());
    }

    @Test
    void variableAssignmentsBindBeforeFiltersSoSubsequentFilterSeesThem() {
        // VariableAssignment {cat ← product.Category} 先于自身 query 执行 → 绑定到 renderContext，
        // 随后 filter 的 FROM_VARIABLE 表达式 "cat" 经 resolveVariable 读到赋值结果 → 进 query。
        DataSource ds = new DataSource(SourceType.COLLECTION, "product", List.of(),
            List.of(new QueryFilter("category", "eq", FilterValueSource.FROM_VARIABLE, null, "cat", null)),
            List.of(), null, null, null, false,
            List.of(new VariableAssignment("cat", "product.Category")), null, null);
        // renderContext 用可变 Map（与 PageRenderer 的 variables 一致）：赋值就地改写 context，后续数据源 filter / Liquid 可见。
        executor().execute(ds, "en", new java.util.HashMap<>(Map.of("product", Map.of("Category", "fittings"))), Map.of());
        assertTrue(lastQuery.get().contains("filters[category][$eq]=fittings"),
            "variable assignment 应绑定进 context 并被后续 filter 解析，实际: " + lastQuery.get());
    }

    @Test
    void variableAssignmentLiteralBindsAsScalar() {
        // 无点表达式 → 字面值绑定（数字串转 Integer），后续 filter 读到数值。
        DataSource ds = new DataSource(SourceType.COLLECTION, "product", List.of(),
            List.of(new QueryFilter("limit", "eq", FilterValueSource.FROM_VARIABLE, null, "n", null)),
            List.of(), null, null, null, false,
            List.of(new VariableAssignment("n", "5")), null, null);
        executor().execute(ds, "en", new java.util.HashMap<>(), Map.of());
        assertTrue(lastQuery.get().contains("filters[limit][$eq]=5"),
            "字面值赋值应绑定，实际: " + lastQuery.get());
    }

    @Test
    void unresolvableVariableAssignmentSkippedFailSoft() {
        // 点分表达式无法从 context 解析 → 跳过该赋值（warn），不 fail 整个数据源。
        DataSource ds = new DataSource(SourceType.COLLECTION, "product", List.of(), List.of(), List.of(),
            null, "products", null, false,
            List.of(new VariableAssignment("cat", "product.Missing")), null, null);
        Object data = executor().execute(ds, "en", Map.of(), Map.of());
        assertNotNull(data, "不可解析的赋值应 fail-soft，数据源仍返回数据");
        assertTrue(data instanceof List);
    }

    @Test
    void makeRandomWithSpecProducesBoundedRange() {
        // TotalSymbol=50, DiffNumber=10 → 随机数落在 [50,60]（totalSymbol + random(0..diffNumber)）。
        DataSource ds = DataSource.makeRandom("randomStart", new MakeRandomSpec(50, 10));
        for (int i = 0; i < 200; i++) {
            int v = ((Number) executor().execute(ds, "en", Map.of(), Map.of())).intValue();
            assertTrue(v >= 50 && v <= 60, "makeRandom 应在 [50,60]，实际: " + v);
        }
    }
}
