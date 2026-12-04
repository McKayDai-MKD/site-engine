package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.SiteProfile;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** SiteRegistryService：站点注册表（设计 §19 AI 路由表）→ 从 site-config 列出/取单个站点档案。 */
class SiteRegistryServiceTest {
    private HttpServer server;
    private SiteRegistryService registry;

    @BeforeEach
    void start() throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/site-configs", exchange -> {
            byte[] body = ("{\"data\":["
                + "{\"site\":\"demo-site\",\"defaultLocale\":\"en\",\"supportedLocales\":[\"en\",\"zh-Hans\"],"
                + "\"brandName\":\"Example Demo\",\"domain\":\"demo.example.com\",\"seoTitle\":\"Demo\"},"
                + "{\"site\":\"ujet-site\",\"defaultLocale\":\"en\",\"supportedLocales\":[\"en\"],"
                + "\"brandName\":\"U-Jet\",\"domain\":\"example.org\",\"seoTitle\":\"U-Jet\"}"
                + "]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        SectionRegistry sections = new SectionRegistry(Map.of("site-config", Section.SYSTEM));
        SiteConfigService siteConfig = new SiteConfigService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            sections, new CacheService(new InMemoryCache(), mapper, 300), mapper);
        registry = new SiteRegistryService(siteConfig);
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void listsAllKnownSites() {
        List<SiteProfile> sites = registry.listSites();
        assertEquals(2, sites.size());
        assertEquals("demo-site", sites.get(0).site());
        assertEquals("en", sites.get(0).defaultLocale());
        assertEquals(List.of("en", "zh-Hans"), sites.get(0).supportedLocales());
        assertEquals("Example Demo", sites.get(0).brandName());
        assertEquals("demo.example.com", sites.get(0).domain());
        assertEquals("ujet-site", sites.get(1).site());
    }

    @Test
    void getsOneSiteDetail() {
        SiteProfile demo = registry.getSite("demo-site");
        assertNotNull(demo);
        assertEquals("demo-site", demo.site());
        assertEquals("Demo", demo.seoTitle());
        assertEquals("demo.example.com", demo.domain());
        assertEquals("https://demo.example.com", demo.baseUrl());
    }

    @Test
    void returnsNullForUnknownSite() {
        assertNull(registry.getSite("no-such-site"));
    }
}