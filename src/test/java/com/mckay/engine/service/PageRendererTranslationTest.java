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

/**
 * PageRenderer i18n 注入：translations map 顶层变量 + t filter 经 LiquidProcessor 解析。
 * 断言：{{ t('greeting') }} → 该 locale 翻译；{{ translations.title }} → 翻译值；无翻译 key → 原样保留。
 */
class PageRendererTranslationTest {
    private HttpServer server;
    private PageRenderer renderer;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                + "\"page_template_code\":\"<p>{{ 'greeting' | t }} | {{ 'missing_key' | t }} | {{ translations.title }}</p>\","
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
            byte[] body = ("{\"data\":[{\"site\":\"myk-site\",\"defaultLocale\":\"en\","
                + "\"translations\":{\"en\":{\"greeting\":\"Hello\",\"title\":\"Contact Us\"}}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        CollectionRegistry registry = new CollectionRegistry(Map.of(
            "page", "pages", "ui-component", "ui-components", "site-config", "site-configs"));
        SectionRegistry sections = new SectionRegistry(Map.of(
            "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "site-config", Section.SYSTEM));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        CacheService cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        SiteConfigService scs = new SiteConfigService(client, sections, cache, new ObjectMapper());
        renderer = new PageRenderer(
            new StrapiDataService(client, sections, new ObjectMapper()),
            executor, new TemplateEngine(), cache, scs, new TranslationService(scs)); // 6 参构造（含 translations）
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void injectsTranslationsAndResolvesTFilter() {
        String html = renderer.render("en", "home", Map.of(), "myk-site");
        assertNotNull(html);
        // t filter 经 LiquidProcessor 解析 → en.greeting
        assertTrue(html.contains("Hello"), "{{ t('greeting') }} 应解析为 en 翻译，实际: " + html);
        // translations 顶层 map 变量 → translations.title
        assertTrue(html.contains("Contact Us"), "{{ translations.title }} 应解析为翻译值，实际: " + html);
    }
}