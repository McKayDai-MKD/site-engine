package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.datasource.*;
import com.mckay.engine.render.TemplateEngine;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PageRendererLegacyTest {
    private HttpServer server;
    private PageRenderer renderer;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                + "\"page_template_code\":\"<download-list></download-list>\","
                + "\"dataSources\":[{\"api_mapping_url\":\"/api/material-centers?populate=*&locale=zh-CN\","
                + "\"reference_identity_symbol\":\"downloads\",\"type\":\"Collection\"}],"
                + "\"variables\":{}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/ui-components", exchange -> {
            byte[] body = ("{\"data\":[{\"componentId\":\"download-list\","
                + "\"templateCode\":\"{% for d in downloads %}<li>{{ d.Name }}</li>{% endfor %}\","
                + "\"defaultVariables\":[]}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/material-centers", exchange -> {
            byte[] body = "{\"data\":[{\"Name\":\"Catalog A\"},{\"Name\":\"Catalog B\"}]}".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        CollectionRegistry registry = new CollectionRegistry(Map.of(
            "page", "pages", "ui-component", "ui-components", "material-center", "material-centers"));
        SectionRegistry sections = new SectionRegistry(Map.of(
            "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "material-center", Section.BUSINESS));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        LegacyDataSourceParser parser = new LegacyDataSourceParser(registry);
        renderer = new PageRenderer(
            new StrapiDataService(client, sections, new ObjectMapper(), parser),
            executor, new TemplateEngine());
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void rendersLegacyDataSourcePageEndToEnd() {
        String html = renderer.render("en", "home", Map.of(), null);
        assertNotNull(html);
        assertTrue(html.contains("<li>Catalog A</li>"));
        assertTrue(html.contains("<li>Catalog B</li>"));
    }

    @Test
    void rendersPageWithMakeRandomDataSource() throws IOException {
        // 渲染 page-news.json 形状：MakeRandom 数据源（randomStart）+ news-centers Collection 数据源。
        // 验证 MakeRandom 在页面链路被正确路由（不崩溃），且后续 Collection 数据源正常渲染。
        HttpServer s = HttpServer.create(new InetSocketAddress(0), 0);
        s.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p2\",\"slug\":\"news\","
                + "\"page_template_code\":\"<news-list></news-list>\","
                + "\"dataSources\":["
                + "{\"api_mapping_url\":null,\"reference_identity_symbol\":\"randomStart\",\"type\":\"MakeRandom\"},"
                + "{\"api_mapping_url\":\"/api/news-centers?filters[Type][$eq]=News&populate=*&sort[0]=createdAt:desc&pagination[page]=1&pagination[pageSize]=3&pagination[withCount]=false&locale=en\","
                + "\"reference_identity_symbol\":\"news\",\"type\":\"Collection\"}],"
                + "\"variables\":{}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.createContext("/api/ui-components", exchange -> {
            byte[] body = ("{\"data\":[{\"componentId\":\"news-list\","
                + "\"templateCode\":\"{% for n in news %}<li>{{ n.Title }}</li>{% endfor %}\","
                + "\"defaultVariables\":[]}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.createContext("/api/news-centers", exchange -> {
            byte[] body = "{\"data\":[{\"Title\":\"News 1\"},{\"Title\":\"News 2\"}]}".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.start();
        try {
            String base = "http://localhost:" + s.getAddress().getPort();
            CollectionRegistry registry = new CollectionRegistry(Map.of(
                "page", "pages", "ui-component", "ui-components",
                "news-center", "news-centers"));
            SectionRegistry sections = new SectionRegistry(Map.of(
                "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "news-center", Section.BUSINESS));
            StrapiClient client = new StrapiClient(base, "test-token");
            DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
            LegacyDataSourceParser parser = new LegacyDataSourceParser(registry);
            PageRenderer r = new PageRenderer(
                new StrapiDataService(client, sections, new ObjectMapper(), parser),
                executor, new TemplateEngine());
            String html = r.render("en", "news", Map.of(), null);
            assertNotNull(html);
            assertTrue(html.contains("<li>News 1</li>"));
            assertTrue(html.contains("<li>News 2</li>"));
        } finally {
            s.stop(0);
        }
    }

    @Test
    void makeRandomChainsIntoConsumerPagination() throws IOException {
        // 验证 MakeRandom → randomStart → 后续 Collection pagination[start]=${randomStart} 的完整链路。
        // MakeRandom 必须在 dataSources 数组中先于消费方出现（PageRenderer 顺序绑定 variables）。
        HttpServer s = HttpServer.create(new InetSocketAddress(0), 0);
        java.util.concurrent.atomic.AtomicReference<String> captured = new java.util.concurrent.atomic.AtomicReference<>();
        s.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p3\",\"slug\":\"gallery\","
                + "\"page_template_code\":\"<gallery-list></gallery-list>\","
                + "\"dataSources\":["
                + "{\"api_mapping_url\":null,\"reference_identity_symbol\":\"randomStart\",\"type\":\"MakeRandom\"},"
                + "{\"api_mapping_url\":\"/api/image-galleries?pagination[start]=${randomStart}&pagination[limit]=10&locale=en\","
                + "\"reference_identity_symbol\":\"galleries\",\"type\":\"Collection\"}"
                + "],\"variables\":{}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.createContext("/api/ui-components", exchange -> {
            byte[] body = ("{\"data\":[{\"componentId\":\"gallery-list\","
                + "\"templateCode\":\"{% for g in galleries %}<li>{{ g.Title }}</li>{% endfor %}\","
                + "\"defaultVariables\":[]}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.createContext("/api/image-galleries", exchange -> {
            captured.set(exchange.getRequestURI().getRawQuery());
            byte[] body = "{\"data\":[{\"Title\":\"Gallery 1\"}]}".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.start();
        try {
            String base = "http://localhost:" + s.getAddress().getPort();
            CollectionRegistry registry = new CollectionRegistry(Map.of(
                "page", "pages", "ui-component", "ui-components", "image-gallery", "image-galleries"));
            SectionRegistry sections = new SectionRegistry(Map.of(
                "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "image-gallery", Section.BUSINESS));
            StrapiClient client = new StrapiClient(base, "test-token");
            DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
            LegacyDataSourceParser parser = new LegacyDataSourceParser(registry);
            PageRenderer r = new PageRenderer(
                new StrapiDataService(client, sections, new ObjectMapper(), parser),
                executor, new TemplateEngine());
            String html = r.render("en", "gallery", Map.of(), null);
            assertNotNull(html);
            assertTrue(html.contains("<li>Gallery 1</li>"));
            String q = captured.get();
            assertNotNull(q, "image-galleries 应被请求");
            assertTrue(q.contains("pagination[start]="), "MakeRandom 应链入 pagination[start]，实际: " + q);
            String startVal = q.replaceAll(".*pagination\\[start\\]=(\\d+).*", "$1");
            int n = Integer.parseInt(startVal);
            assertTrue(n >= 0 && n <= 100, "start 应为 MakeRandom 生成的 [0,100]，实际: " + n);
        } finally {
            s.stop(0);
        }
    }
}
