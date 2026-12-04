package com.mckay.engine.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.mckay.engine.service.PageSlugService;
import com.mckay.engine.service.SeoService;
import com.mckay.engine.service.SiteConfigService;
import com.mckay.engine.service.SiteResolver;
import com.sun.net.httpserver.HttpServer;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SitemapController：GET /sitemap.xml → urlset XML（多语言 + hreflang）；GET /robots.txt → 指向 sitemap。
 */
class SitemapControllerTest {
    private HttpServer server;
    private SitemapController ctrl;
    private SeoService seo;
    private static final String BASE = "https://www.example.com";

    @BeforeEach
    void start() throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        CacheService cache = new CacheService(new InMemoryCache(), mapper, 300);
        server = HttpServer.create(new InetSocketAddress(0), 0);
        int port = server.getAddress().getPort();
        server.createContext("/api/site-configs", exchange -> {
            String site = siteFromQuery(exchange.getRequestURI().getQuery());
            String brand = "adapter".equals(site) ? "AdapterWorks" : "Example Tech";
            String body = "{\"data\":[{\"site\":\"" + site + "\",\"defaultLocale\":\"en\","
                + "\"supportedLocales\":[\"en\",\"zh-Hans\"],\"brandName\":\"" + brand + "\","
                + "\"domain\":\"https://www.example.com\",\"seoTitle\":\"Example\"}]}";
            byte[] raw = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, raw.length);
            exchange.getResponseBody().write(raw);
            exchange.close();
        });
        server.createContext("/api/pages", exchange -> {
            String body = "{\"data\":["
                + "{\"documentId\":\"p1\",\"slug\":\"home\",\"locale\":\"en\",\"updatedAt\":\"2026-08-01T10:00:00.000Z\"},"
                + "{\"documentId\":\"p2\",\"slug\":\"home\",\"locale\":\"zh-Hans\",\"updatedAt\":\"2026-08-03T10:00:00.000Z\"}"
                + "]}";
            byte[] raw = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, raw.length);
            exchange.getResponseBody().write(raw);
            exchange.close();
        });
        server.start();
        SectionRegistry sections = new SectionRegistry(Map.of("page", Section.TEMPLATE, "site-config", Section.SYSTEM));
        SiteConfigService siteConfig = new SiteConfigService(
            new StrapiClient("http://localhost:" + port, "test-token"), sections, cache, mapper);
        PageSlugService pageSlugs = new PageSlugService(
            new StrapiClient("http://localhost:" + port, "test-token"), sections, cache, mapper);
        seo = new SeoService(siteConfig, pageSlugs, BASE, "default", mapper);
        ctrl = new SitemapController(seo);
    }

    @AfterEach
    void stop() { server.stop(0); }

    /** 从 Strapi site filter 查询串解析 site：`filters[site][$eq]=adapter` → adapter。 */
    private static String siteFromQuery(String query) {
        if (query == null) return "default";
        for (String pair : query.split("&")) {
            if (pair.startsWith("filters[site][$eq]=")) {
                return pair.substring("filters[site][$eq]=".length());
            }
        }
        return "default";
    }

    @Test
    void sitemapReturnsXmlWithUrlsetAndLoc() {
        HttpResponse<String> resp = ctrl.sitemap(HttpRequest.GET("/sitemap.xml"));
        assertEquals(200, resp.getStatus().getCode());
        assertEquals(MediaType.APPLICATION_XML, resp.getContentType().map(io.micronaut.http.MediaType::getName).orElse(null));
        String body = resp.body();
        assertTrue(body.contains("<urlset"), "sitemap 应含 <urlset>");
        assertTrue(body.contains("<loc>https://www.example.com/en/home</loc>"), "应含页面 URL");
        assertTrue(body.contains("hreflang=\"zh-Hans\""), "应含多语言 hreflang");
    }

    @Test
    void robotsReturnsAllowAllAndSitemapUrl() {
        HttpResponse<String> resp = ctrl.robots();
        assertEquals(200, resp.getStatus().getCode());
        String body = resp.body();
        assertTrue(body.contains("User-agent: *"));
        assertTrue(body.contains("Allow: /"));
        assertTrue(body.contains("Sitemap: " + BASE + "/sitemap.xml"));
    }

    @Test
    void robotsPointsToRequestHost() {
        // 多租户：Host: hose.mk-service.cn + X-Forwarded-Proto: https → Sitemap 指向该请求 Host 的 sitemap
        SiteResolver resolver = SiteResolver.host("mk-service.cn");
        SitemapController hosted = new SitemapController(seo, resolver);
        HttpResponse<String> resp = hosted.robots(
            HttpRequest.GET("/robots.txt").header("Host", "hose.mk-service.cn").header("X-Forwarded-Proto", "https"));
        assertEquals(200, resp.getStatus().getCode());
        String body = resp.body();
        assertTrue(body.contains("Sitemap: https://hose.mk-service.cn/sitemap.xml"),
            "robots 应按请求 Host + 转发 scheme 拼 sitemap，实际: " + body);
    }

    @Test
    void resolvesSiteFromHost() {
        // Host 优先 + Fixed 回退：Host → 非默认 site；sitemap 仍按该 site 渲染出有效 urlset（不报错不空）
        SiteResolver resolver = SiteResolver.composite(
            SiteResolver.host("mk-service.cn"), SiteResolver.fixed("failsafe"));
        SitemapController hosted = new SitemapController(seo, resolver);
        HttpResponse<String> resp = hosted.sitemap(
            HttpRequest.GET("/sitemap.xml").header("Host", "adapter.mk-service.cn"));
        assertEquals(200, resp.getStatus().getCode());
        String body = resp.body();
        assertTrue(body.contains("<urlset"), "按 Host 解析 site 后 sitemap 仍应渲染 urlset");
        assertTrue(body.contains("<loc>https://www.example.com/en/home</loc>"), "应含页面 URL");
    }
}