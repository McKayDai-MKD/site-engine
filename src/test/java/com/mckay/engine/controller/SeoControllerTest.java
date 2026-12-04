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
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** SeoController：GET /llms.txt → 站点 AI 摘要；GET /jsonld → Organization 结构化数据块。多租户按 Host 解析 site。 */
class SeoControllerTest {
    private HttpServer server;
    private SeoController ctrl;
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
            String brand = "hose".equals(site) ? "HosePro"
                : ("adapter".equals(site) ? "AdapterWorks" : "Example Tech");
            String body = "{\"data\":[{\"site\":\"" + site + "\",\"defaultLocale\":\"en\","
                + "\"supportedLocales\":[\"en\"],\"brandName\":\"" + brand + "\","
                + "\"domain\":\"https://www.example.com\",\"seoTitle\":\"Example Cross-border Engineering\"}]}";
            byte[] raw = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, raw.length);
            exchange.getResponseBody().write(raw);
            exchange.close();
        });
        server.createContext("/api/pages", exchange -> {
            String body = "{\"data\":["
                + "{\"documentId\":\"p1\",\"slug\":\"home\",\"locale\":\"en\",\"updatedAt\":\"2026-08-01T10:00:00.000Z\"}"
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
        ctrl = new SeoController(seo);
    }

    @AfterEach
    void stop() { server.stop(0); }

    /** 从 Strapi site filter 查询串解析 site：`filters[site][$eq]=hose` → hose。 */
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
    void llmsTxtReturnsTextWithTitle() {
        HttpResponse<String> resp = ctrl.llmsTxt(HttpRequest.GET("/llms.txt"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("Example Tech"));
        assertTrue(resp.body().contains("https://www.example.com/en/home"));
    }

    @Test
    void jsonldReturnsOrganizationScript() {
        HttpResponse<String> resp = ctrl.jsonld(HttpRequest.GET("/jsonld"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().startsWith("<script type=\"application/ld+json\">"));
        assertTrue(resp.body().contains("\"@type\":\"Organization\""));
    }

    @Test
    void resolvesSiteFromHost() {
        // Host 优先 + Fixed 回退：hose.mk-service.cn → hose 站 brandName
        SiteResolver resolver = SiteResolver.composite(
            SiteResolver.host("mk-service.cn"), SiteResolver.fixed("failsafe"));
        SeoController hosted = new SeoController(seo, resolver);
        HttpResponse<String> resp = hosted.jsonld(
            HttpRequest.GET("/jsonld").header("Host", "hose.mk-service.cn"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("HosePro"), "Host 解析应命中 hose 站 brandName");
    }
}