package com.mckay.engine.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.SiteProfile;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.mckay.engine.service.SiteConfigService;
import com.mckay.engine.service.SiteRegistryService;
import com.sun.net.httpserver.HttpServer;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** SiteController：GET /internal-api/sites（AI/运维路由表）→ 列出站点；GET /internal-api/sites/{site} → 单个站点档案。 */
class SiteControllerTest {
    private HttpServer server;
    private SiteController ctrl;

    @BeforeEach
    void start() throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/site-configs", exchange -> {
            byte[] body = ("{\"data\":["
                + "{\"site\":\"demo-site\",\"defaultLocale\":\"en\",\"supportedLocales\":[\"en\",\"zh-Hans\"],"
                + "\"brandName\":\"Example Demo\",\"domain\":\"https://demo.example.com\",\"seoTitle\":\"Demo\"}"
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
        ctrl = new SiteController(new SiteRegistryService(siteConfig));
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void listsSites() {
        HttpResponse<List<SiteProfile>> resp = ctrl.listSites();
        assertEquals(200, resp.getStatus().getCode());
        List<SiteProfile> sites = resp.body();
        assertEquals(1, sites.size());
        assertEquals("demo-site", sites.get(0).site());
        assertEquals("en", sites.get(0).defaultLocale());
        assertEquals("Example Demo", sites.get(0).brandName());
    }

    @Test
    void getsOneSite() {
        HttpResponse<SiteProfile> resp = ctrl.getSite("demo-site");
        assertEquals(200, resp.getStatus().getCode());
        assertEquals("demo-site", resp.body().site());
        assertEquals("https://demo.example.com", resp.body().baseUrl());
        assertEquals("Demo", resp.body().seoTitle());
    }

    @Test
    void unknownSiteReturns404() {
        HttpResponse<SiteProfile> resp = ctrl.getSite("nope");
        assertEquals(HttpStatus.NOT_FOUND, resp.getStatus());
    }
}