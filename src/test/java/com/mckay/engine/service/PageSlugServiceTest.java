package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PageSlugService：列出已发布 page 的 slug+updatedAt（sitemap 数据源），带缓存。
 * load 受 SectionRegistry 分区 gate（page 必须 TEMPLATE，否则抛 IllegalArgumentException），失败/空降级空列表。
 */
class PageSlugServiceTest {
    private HttpServer server;
    private CacheService cache;
    private PageSlugService svc;
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<Integer> status = new AtomicReference<>(200);
    private final AtomicInteger hits = new AtomicInteger();

    @BeforeEach
    void start() throws IOException {
        cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            hits.incrementAndGet();
            int code = status.get();
            String payload = body.get();
            byte[] raw = (payload == null ? "{\"data\":[]}" : payload).getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, raw.length);
            exchange.getResponseBody().write(raw);
            exchange.close();
        });
        server.start();
        SectionRegistry template = new SectionRegistry(Map.of("page", Section.TEMPLATE));
        svc = new PageSlugService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            template, cache, new ObjectMapper());
    }

    @AfterEach
    void stop() { server.stop(0); }

    private void stubPages(String json) { body.set(json); status.set(200); }

    private static String pageRow(String documentId, String slug, String locale, String updatedAt) {
        return "{\"documentId\":\"" + documentId + "\",\"slug\":\"" + slug + "\",\"locale\":\""
            + (locale == null ? "" : locale) + "\",\"updatedAt\":\"" + updatedAt + "\"}";
    }

    @Test
    void listsPublishedPageSlugs() {
        stubPages("{\"data\":["
            + pageRow("p1", "home", "en", "2026-08-01T10:00:00.000Z") + ","
            + pageRow("p2", "about", "en", "2026-08-02T10:00:00.000Z") + ","
            + pageRow("p3", "home", "zh-Hans", "2026-08-03T10:00:00.000Z")
            + "],\"meta\":{}}");
        List<PageSlugService.PageRef> pages = svc.listPublishedPages("default");
        assertEquals(3, pages.size());
        assertEquals("home", pages.get(0).slug());
        assertEquals("2026-08-01T10:00:00.000Z", pages.get(0).updatedAt());
        assertEquals("zh-Hans", pages.get(2).locale());
    }

    @Test
    void skipsRowsWithoutSlug() {
        stubPages("{\"data\":["
            + pageRow("p1", "home", "en", "2026-08-01T10:00:00.000Z") + ","
            + "{\"documentId\":\"p2\",\"slug\":null,\"locale\":\"en\",\"updatedAt\":null}"
            + "],\"meta\":{}}");
        List<PageSlugService.PageRef> pages = svc.listPublishedPages("default");
        assertEquals(1, pages.size());
        assertEquals("home", pages.get(0).slug());
    }

    @Test
    void cachesResultAcrossCalls() {
        stubPages("{\"data\":[" + pageRow("p1", "home", "en", "2026-08-01T10:00:00.000Z") + "],\"meta\":{}}");
        svc.listPublishedPages("default");
        svc.listPublishedPages("default");
        assertEquals(1, hits.get(), "第二次调用应命中缓存，不重复打 Strapi");
    }

    @Test
    void honorsConfiguredSlugFieldForZhjCamelCase() {
        // legacy 站无 site-config、page 集合 slug 字段为大写 Slug（非引擎默认小写 slug）
        // → sitemap 必须仍能按 pages 枚举出 URL，而非空 urlset
        stubPages("{\"data\":["
            + "{\"documentId\":\"p1\",\"Slug\":\"home\",\"locale\":\"zh-CN\",\"updatedAt\":\"2026-08-01T10:00:00.000Z\"},"
            + "{\"documentId\":\"p2\",\"Slug\":\"about\",\"locale\":\"zh-CN\",\"updatedAt\":\"2026-08-02T10:00:00.000Z\"}"
            + "],\"meta\":{}}");
        PageSlugService svcZhj = new PageSlugService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            new SectionRegistry(Map.of("page", Section.TEMPLATE)), cache, new ObjectMapper(), "Slug");
        List<PageSlugService.PageRef> pages = svcZhj.listPublishedPages("default");
        assertFalse(pages.isEmpty(), "配置大写 Slug 字段时应能枚举 pages，而非空 sitemap 数据源");
        assertEquals("home", pages.get(0).slug());
        assertEquals("zh-CN", pages.get(0).locale());
    }

    @Test
    void emptyDataReturnsEmptyList() {
        stubPages("{\"data\":[],\"meta\":{}}");
        assertTrue(svc.listPublishedPages("default").isEmpty());
    }

    @Test
    void httpErrorFallsBackToEmptyNotThrows() {
        status.set(500);
        assertTrue(svc.listPublishedPages("default").isEmpty(), "Strapi 不可达 → 空列表而非抛异常");
    }

    @Test
    void gatedWhenPageNotTemplateSection() {
        SectionRegistry nonTemplate = new SectionRegistry(Map.of("page", Section.BUSINESS));
        PageSlugService svc2 = new PageSlugService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            nonTemplate, cache, new ObjectMapper());
        assertThrows(IllegalArgumentException.class, () -> svc2.listPublishedPages("default"),
            "page 必须 TEMPLATE 段，否则抛配置错误");
    }
}