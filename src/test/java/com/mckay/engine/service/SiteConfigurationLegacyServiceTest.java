package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** SiteConfigurationLegacyService：读 legacy site-configuration 单例 SiteSEOConfig → Map（首字母大写键）。 */
class SiteConfigurationLegacyServiceTest {
    private HttpServer server;
    private String base;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/site-configuration", exchange -> {
            byte[] body = ("{\"data\":{\"id\":1,\"documentId\":\"cbk1\","
                + "\"publishedAt\":\"2025-10-22T04:07:46.378Z\",\"locale\":\"en\","
                + "\"SiteSEOConfig\":{\"id\":3,"
                + "\"Title\":\"Laike Title\",\"MetaKeywords\":\"kw1,kw2\","
                + "\"MetaDescription\":\"desc\",\"CanonicalUrlLink\":null}}}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/custom-collection", exchange -> {
            byte[] body = ("{\"data\":{\"SiteSEOConfig\":{\"Title\":\"Custom Col Title\"}}}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        base = "http://localhost:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void readsSiteSeoConfigWithFirstCapKeys() {
        CacheService cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        SiteConfigurationLegacyService svc = new SiteConfigurationLegacyService(
            new StrapiClient(base, "t"), cache, new ObjectMapper());
        Map<String, Object> seo = svc.getSiteSeoConfig("en");
        assertEquals("Laike Title", seo.get("Title"));
        assertEquals("kw1,kw2", seo.get("MetaKeywords"));
        assertEquals("desc", seo.get("MetaDescription"));
        // CanonicalUrlLink 为 null → 不注入（规避 Map/liqp null 处理不一致）
        assertFalse(seo.containsKey("CanonicalUrlLink"), "null 字段不应注入: " + seo);
    }

    @Test
    void respectsCustomCollectionName() {
        CacheService cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        SiteConfigurationLegacyService svc = new SiteConfigurationLegacyService(
            new StrapiClient(base, "t"), cache, new ObjectMapper(), "custom-collection");
        Map<String, Object> seo = svc.getSiteSeoConfig("en");
        assertEquals("Custom Col Title", seo.get("Title"));
    }

    @Test
    void degradesToEmptyOnMissingCollection() {
        CacheService cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        // 不存在的集合 → 404 → StrapiQueryException → 空 Map（additive no-op）
        SiteConfigurationLegacyService svc = new SiteConfigurationLegacyService(
            new StrapiClient(base, "t"), cache, new ObjectMapper(), "does-not-exist");
        assertTrue(svc.getSiteSeoConfig("en").isEmpty());
    }
}