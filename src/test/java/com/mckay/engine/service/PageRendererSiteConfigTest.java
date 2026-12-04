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

import static org.junit.jupiter.api.Assertions.*;

class PageRendererSiteConfigTest {
    private HttpServer server;
    private PageRenderer renderer;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                + "\"page_template_code\":\"<b>{{ brandName }} | {{ defaultLocale }} | {{ siteConfig.brandName }}</b>\","
                + "\"dataSources\":[],\"variables\":{}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/ui-components", exchange -> {
            byte[] body = "{\"data\":[]}".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/site-configs", exchange -> {
            // 真实 Strapi 载荷（含元数据字段）——验证 @JsonIgnoreProperties + site 映射
            byte[] body = ("{\"data\":[{\"id\":1,\"documentId\":\"sc1\","
                + "\"createdAt\":\"2026-01-01T00:00:00.000Z\",\"updatedAt\":\"2026-01-01T00:00:00.000Z\","
                + "\"publishedAt\":\"2026-01-01T00:00:00.000Z\",\"locale\":\"en\","
                + "\"site\":\"myk-site\",\"defaultLocale\":\"en\","
                + "\"supportedLocales\":[\"en\"],\"brandName\":\"Example Tech\","
                + "\"domain\":\"\",\"seoTitle\":\"\"}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        CollectionRegistry registry = new CollectionRegistry(Map.of("page", "pages", "ui-component", "ui-components", "site-config", "site-configs"));
        SectionRegistry sections = new SectionRegistry(Map.of(
            "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "site-config", Section.SYSTEM));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        CacheService cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        SiteConfigService scs = new SiteConfigService(client, sections, cache, new ObjectMapper());
        renderer = new PageRenderer(
            new StrapiDataService(client, sections, new ObjectMapper()),
            executor, new TemplateEngine(), cache, scs); // 5 参构造
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void injectsSiteConfigIntoLiquidVariables() {
        String html = renderer.render("en", "home", Map.of(), "myk-site");
        assertNotNull(html);
        assertTrue(html.contains("Example Tech | en | Example Tech"),
            "brandName/defaultLocale/siteConfig 应从 site-config 注入，实际: " + html);
    }
}
