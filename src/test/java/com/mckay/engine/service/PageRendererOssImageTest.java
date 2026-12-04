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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** OSS 图片模式（§18.2 D21）端到端：site-config imageStorage=oss 时 <picture-pic> 直出 OSS x-oss-process，不走本地 /img/。 */
class PageRendererOssImageTest {
    private HttpServer server;
    private PageRenderer renderer;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                + "\"page_template_code\":\"<picture-pic source=\\\"product-a.jpg\\\" alt=\\\"A\\\" width=\\\"640\\\"></picture-pic>\","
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
            // 真实 Strapi 载荷（含元数据 + imageStorage=oss 开关 + OSS 域名）
            byte[] body = ("{\"data\":[{\"id\":1,\"documentId\":\"sc1\","
                + "\"createdAt\":\"2026-01-01T00:00:00.000Z\",\"updatedAt\":\"2026-01-01T00:00:00.000Z\","
                + "\"publishedAt\":\"2026-01-01T00:00:00.000Z\",\"locale\":\"en\","
                + "\"site\":\"myk-site\",\"defaultLocale\":\"en\","
                + "\"supportedLocales\":[\"en\"],\"brandName\":\"Example Tech\","
                + "\"domain\":\"\",\"seoTitle\":\"\","
                + "\"imageStorage\":\"oss\",\"ossDomain\":\"https://img.example.com\",\"ossProcess\":\"\"}]}").getBytes();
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
    void ossSiteConfigRendersPicturePicWithOssUrls() {
        String html = renderer.render("en", "home", Map.of(), "myk-site");
        assertNotNull(html);
        assertTrue(html.contains("https://img.example.com/product-a.jpg?x-oss-process=image/resize,w_640"),
            "OSS 模式 img src 应指向 OSS 域名 + x-oss-process，实际: " + html);
        assertTrue(html.contains("x-oss-process=image/resize,w_640/format,webp"),
            "OSS webp source 应含 format,webp，实际: " + html);
        assertFalse(html.contains("/img/"),
            "OSS 模式不应走本地 /img/ 派生，实际: " + html);
    }
}