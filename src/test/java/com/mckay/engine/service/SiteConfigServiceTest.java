package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.SiteConfiguration;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SiteConfigServiceTest {
    private HttpServer server;
    private SectionRegistry sections;
    private SiteConfigService service;
    private final AtomicInteger requests = new AtomicInteger();

    @BeforeEach
    void start() throws IOException {
        sections = new SectionRegistry(Map.of("site-config", Section.SYSTEM));
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/site-configs", exchange -> {
            requests.incrementAndGet();
            byte[] body = ("{\"data\":[{\"id\":1,\"documentId\":\"sc1\","
                + "\"createdAt\":\"2026-01-01T00:00:00.000Z\",\"updatedAt\":\"2026-01-01T00:00:00.000Z\","
                + "\"publishedAt\":\"2026-01-01T00:00:00.000Z\",\"locale\":\"en\","
                + "\"site\":\"myk-site\",\"defaultLocale\":\"en\","
                + "\"supportedLocales\":[\"en\",\"zh-Hans\"],\"brandName\":\"Example Tech\","
                + "\"domain\":\"example.com\",\"seoTitle\":\"Example\"}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        service = new SiteConfigService(
            new StrapiClient(base, "test-token"), sections,
            new CacheService(new InMemoryCache(), new ObjectMapper(), 300), new ObjectMapper());
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void readsAndParsesSiteConfig() {
        SiteConfiguration cfg = service.getSiteConfig("myk-site");
        assertNotNull(cfg);
        assertEquals("myk-site", cfg.site());
        assertEquals("en", cfg.defaultLocale());
        assertEquals(List.of("en", "zh-Hans"), cfg.supportedLocales());
        assertEquals("Example Tech", cfg.brandName());
        assertEquals("example.com", cfg.domain());
        assertEquals("Example", cfg.seoTitle());
    }

    @Test
    void cachesSiteConfig() {
        service.getSiteConfig("myk-site");
        int afterFirst = requests.get();
        assertEquals(1, afterFirst);
        service.getSiteConfig("myk-site");
        assertEquals(afterFirst, requests.get(), "再次读取应命中缓存");
    }

    @Test
    void fallsBackToDefaultsWhenEmpty() throws IOException {
        server.removeContext("/api/site-configs");
        server.createContext("/api/site-configs", exchange -> {
            byte[] body = "{\"data\":[]}".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        SiteConfiguration cfg = service.getSiteConfig("myk-site");
        assertNotNull(cfg);
        assertEquals("myk-site", cfg.site());
        assertEquals("en", cfg.defaultLocale());
    }

    @Test
    void listsAllSiteConfigs() throws IOException {
        server.removeContext("/api/site-configs");
        server.createContext("/api/site-configs", exchange -> {
            byte[] body = ("{\"data\":["
                + "{\"site\":\"myk-site\",\"defaultLocale\":\"en\",\"supportedLocales\":[\"en\",\"zh-Hans\"],"
                + "\"brandName\":\"Example Tech\",\"domain\":\"example.com\",\"seoTitle\":\"Example\"},"
                + "{\"site\":\"ujet-site\",\"defaultLocale\":\"en\",\"supportedLocales\":[\"en\"],"
                + "\"brandName\":\"U-Jet\",\"domain\":\"example.org\",\"seoTitle\":\"U-Jet\"}"
                + "]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        java.util.List<SiteConfiguration> all = service.listSiteConfigs();
        assertEquals(2, all.size());
        assertEquals("myk-site", all.get(0).site());
        assertEquals(List.of("en", "zh-Hans"), all.get(0).supportedLocales());
        assertEquals("ujet-site", all.get(1).site());
    }

    @Test
    void rejectsNonSystemCollection() {
        SectionRegistry bad = new SectionRegistry(Map.of("site-config", Section.BUSINESS));
        SiteConfigService svc = new SiteConfigService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            bad, new CacheService(new InMemoryCache(), new ObjectMapper(), 300), new ObjectMapper());
        assertThrows(IllegalArgumentException.class, () -> svc.getSiteConfig("myk-site"));
    }
}
