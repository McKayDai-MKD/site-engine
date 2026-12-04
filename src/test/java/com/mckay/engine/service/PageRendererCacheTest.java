package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.CollectionRegistry;
import com.mckay.engine.datasource.DataSourceExecutor;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.datasource.StrapiQueryBuilder;
import com.mckay.engine.render.TemplateEngine;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PageRendererCacheTest {
    private HttpServer server;
    private PageRenderer renderer;
    private CacheService cacheService;
    private final AtomicInteger strapiRequests = new AtomicInteger();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            strapiRequests.incrementAndGet();
            String query = exchange.getRequestURI().getQuery();
            String body;
            if (query != null && query.contains("nope")) {
                // 页面不存在 → Strapi 返回空 data → getPage 返回 null
                body = "{\"data\":[]}";
            } else if (query != null && query.contains("error")) {
                // 业务数据源指向 500 端点 → 降级为空区块（与 PageRendererTest.error 场景一致）
                body = "{\"data\":[{\"documentId\":\"p2\",\"slug\":\"error\","
                    + "\"page_template_code\":\"<product-list></product-list>\","
                    + "\"dataSources\":[{\"sourceType\":\"COLLECTION\",\"collectionName\":\"error-collection\","
                    + "\"fields\":[],\"filters\":[],\"sort\":[],\"pagination\":{\"start\":null,\"limit\":null},"
                    + "\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}],"
                    + "\"variables\":{}}]}";
            } else {
                body = "{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                    + "\"page_template_code\":\"<b>{{ Title }}</b>\","
                    + "\"dataSources\":[],\"variables\":{\"Title\":\"Home\"}}]}";
            }
            byte[] bytes = body.getBytes();
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/api/ui-components", exchange -> {
            strapiRequests.incrementAndGet();
            byte[] body = "{\"data\":[]}".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/error-collections", exchange -> {
            // 业务数据源 500（Strapi 部分故障）→ 触发 StrapiQueryException → 渲染降级
            strapiRequests.incrementAndGet();
            byte[] body = "{}".getBytes();
            exchange.sendResponseHeaders(500, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        CollectionRegistry registry = new CollectionRegistry(Map.of("page", "pages", "ui-component", "ui-components",
            "error-collection", "error-collections"));
        SectionRegistry sections = new SectionRegistry(Map.of("page", Section.TEMPLATE, "ui-component", Section.TEMPLATE,
            "error-collection", Section.BUSINESS));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        cacheService = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        renderer = new PageRenderer(
            new StrapiDataService(client, sections, new ObjectMapper()),
            executor, new TemplateEngine(), cacheService); // 4 参构造（cacheService 传入，SiteConfigService 待 Task 10）
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void secondRenderHitsHtmlCacheNoStrapiCall() {
        String first = renderer.render("en", "home", Map.of(), null);
        assertNotNull(first);
        int afterFirst = strapiRequests.get();
        assertTrue(afterFirst > 0, "首次渲染应有 Strapi 调用");
        String second = renderer.render("en", "home", Map.of(), null);
        assertEquals(first, second);
        assertEquals(afterFirst, strapiRequests.get(), "缓存命中后第二次 render 不应再调 Strapi");
    }

    @Test
    void differentQueryParamsProduceDistinctCacheEntries() {
        String a = renderer.render("en", "home", Map.of("category", "fittings"), null);
        int afterA = strapiRequests.get();
        String b = renderer.render("en", "home", Map.of("category", "hoses"), null);
        int afterB = strapiRequests.get();
        assertTrue(afterB > afterA, "不同 queryParams → 不同 key → 第二次应 miss（Strapi 调用增加）");
        renderer.render("en", "home", Map.of("category", "fittings"), null);
        assertEquals(afterB, strapiRequests.get(), "回到第一个 key → 命中缓存，Strapi 调用不再增加");
    }

    @Test
    void missingPageNegativeCached() {
        // 缺失页 negative cache：页面不存在(null)写短 TTL marker，第二次渲染同 key 不再打 Strapi。
        assertNull(renderer.render("en", "nope", Map.of(), null));
        int afterFirst = strapiRequests.get();
        assertTrue(afterFirst > 0, "首次渲染缺失页应有 Strapi 调用");
        assertNull(renderer.render("en", "nope", Map.of(), null), "缺失页仍返回 null");
        assertEquals(afterFirst, strapiRequests.get(),
            "negative cache 命中后第二次渲染缺失页不应再调 Strapi，实际请求数: " + afterFirst + " → " + strapiRequests.get());
    }

    @Test
    void missingPageNegativeCacheDoesNotPolluteNormalHtmlKey() {
        // negative marker 用独立 key 前缀，不覆盖/污染正常 HTML 缓存 key。
        renderer.render("en", "nope", Map.of(), null);
        String htmlKey = com.mckay.engine.util.CacheKeyGenerator.pageHtml("en", "nope", null, Map.of());
        assertNull(cacheService.get(htmlKey), "缺失页不应写正常 HTML 缓存 key（marker 独立前缀）");
    }

    @Test
    void degradedRenderIsNotCached() {
        // 业务数据源 500 → 降级渲染（空区块）。降级 HTML 不应写缓存：第二次 render 必须再调 Strapi，
        // 否则 Strapi 恢复后空区块会残留整个 TTL（300s）。
        String first = renderer.render("en", "error", Map.of(), null);
        assertNotNull(first);
        int afterFirst = strapiRequests.get();
        String second = renderer.render("en", "error", Map.of(), null);
        assertEquals(first, second);
        assertTrue(strapiRequests.get() > afterFirst,
            "降级渲染不应写缓存 → 第二次 render 应再次调 Strapi，实际请求数: " + afterFirst + " → " + strapiRequests.get());
    }
}
