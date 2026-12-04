package com.mckay.engine.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.CollectionRegistry;
import com.mckay.engine.datasource.DataSourceExecutor;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.datasource.StrapiQueryBuilder;
import com.mckay.engine.render.TemplateEngine;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.mckay.engine.service.PageRenderer;
import com.mckay.engine.service.StrapiDataService;
import com.sun.net.httpserver.HttpServer;
import io.micronaut.http.HttpResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * POST /internal-api/page/preview（§6.4 页面级预览，供 Strapi admin DataSource 编辑 UI 预览面板调用）。
 * 语义与 MCP site_preview_page 对齐：调 PageRenderer.renderPreview（fresh 不读缓存），页面不存在 → 404。
 */
class PagePreviewControllerTest {
    private HttpServer server;
    private PagePreviewController controller;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            String body;
            if (query != null && query.contains("missing")) {
                body = "{\"data\":[]}"; // 页面不存在 → 空 data
            } else {
                body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                    + "\"page_template_code\":\"<b>{{ Title }}</b>\","
                    + "\"dataSources\":[],\"variables\":{\"Title\":\"Welcome\"}}]}");
            }
            byte[] bytes = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/api/ui-components", exchange -> {
            byte[] body = "{\"data\":[]}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        CollectionRegistry registry = new CollectionRegistry(Map.of("page", "pages", "ui-component", "ui-components"));
        SectionRegistry sections = new SectionRegistry(Map.of("page", Section.TEMPLATE, "ui-component", Section.TEMPLATE,
            "site-config", Section.SYSTEM));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        PageRenderer renderer = new PageRenderer(new StrapiDataService(client, sections, mapper), executor, new TemplateEngine());
        controller = new PagePreviewController(renderer);
    }

    @AfterEach
    void stop() { server.stop(0); }

    /** 便捷：构造 §6.4 body 的 JsonNode。 */
    private ObjectNode body(String locale, String slug, String site, String itemSlug, Map<String, String> queryParams) {
        ObjectNode b = mapper.createObjectNode();
        if (locale != null) b.put("locale", locale);
        if (slug != null) b.put("slug", slug);
        if (site != null) b.put("site", site);
        if (itemSlug != null) b.put("itemSlug", itemSlug);
        if (queryParams != null && !queryParams.isEmpty()) {
            ObjectNode qp = b.putObject("queryParams");
            queryParams.forEach(qp::put);
        }
        return b;
    }

    @Test
    void previewRouteReturnsRenderedHtml() {
        HttpResponse<String> resp = controller.route(body("en", "home", null, null, Map.of()));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("<b>Welcome</b>"), "应渲染页面 HTML，实际: " + resp.body());
    }

    @Test
    void previewRouteMissingPageReturns404() {
        HttpResponse<String> resp = controller.route(body("en", "missing", null, null, Map.of()));
        assertEquals(404, resp.getStatus().getCode());
    }

    @Test
    void previewPassesQueryParamsThrough() {
        // queryParams 透传（MCP site_preview_page 同款）：带参数仍走动态渲染
        HttpResponse<String> resp = controller.route(body("en", "home", null, null, Map.of("category", "fittings")));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("Welcome"));
    }

    @Test
    void previewSupportsSiteAndItemSlug() {
        // site/itemSlug 语义透传（当下 renderPreview 不变式，itemSlug 供 FromSlug 详情页）——不抛异常即可
        HttpResponse<String> resp = controller.route(body("en", "home", "demo-site", "ITEM", Map.of()));
        assertEquals(200, resp.getStatus().getCode());
    }

    @Test
    void testablePreviewMethodRenders() {
        String html = controller.preview("en", "home", null, null, Map.of());
        assertNotNull(html);
        assertTrue(html.contains("<b>Welcome</b>"));
    }

    @Test
    void testablePreviewMethodMissingReturnsNull() {
        assertNull(controller.preview("en", "missing", null, null, Map.of()));
    }
}