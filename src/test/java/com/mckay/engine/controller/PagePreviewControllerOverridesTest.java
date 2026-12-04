package com.mckay.engine.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mckay.engine.datasource.CollectionRegistry;
import com.mckay.engine.datasource.DataSourceExecutor;
import com.mckay.engine.datasource.LegacyDataSourceParser;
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
 * §6.4 端点接线：POST /internal-api/page/preview 的 dataSourceOverrides / contextObject 实际透传到 renderPreview
 * （而非接收忽略）。页面含 products 数据源，覆盖后输出反映覆盖值。
 */
class PagePreviewControllerOverridesTest {
    private HttpServer server;
    private PagePreviewController controller;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\",\"pageTemplateCode\":\"<page></page>\","
                + "\"dataSources\":[{\"id\":2,\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\","
                + "\"fields\":[{\"fieldName\":\"name\"}],\"filters\":[],\"sort\":[],\"pagination\":null,"
                + "\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}],\"variables\":{}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/ui-components", exchange -> {
            byte[] body = ("{\"data\":[{\"componentId\":\"page\",\"templateCode\":"
                + "\"{% for p in products %}<li>{{ p.name }}</li>{% endfor %}\",\"defaultVariables\":[]}]}")
                .getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/products", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p-1\",\"name\":\"Hose\"},"
                + "{\"documentId\":\"p-2\",\"name\":\"Adapter\"}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        CollectionRegistry registry = new CollectionRegistry(Map.of(
            "page", "pages", "ui-component", "ui-components", "product", "products"));
        SectionRegistry sections = new SectionRegistry(Map.of(
            "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "product", Section.BUSINESS));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        PageRenderer renderer = new PageRenderer(
            new StrapiDataService(client, sections, mapper, new LegacyDataSourceParser(registry)),
            executor, new TemplateEngine());
        controller = new PagePreviewController(renderer);
    }

    @AfterEach
    void stop() { server.stop(0); }

    private ObjectNode body(Map<String, Object> overrides, Map<String, Object> contextObject) {
        ObjectNode b = mapper.createObjectNode();
        b.put("locale", "en");
        b.put("slug", "home");
        if (overrides != null) b.set("dataSourceOverrides", mapper.valueToTree(overrides));
        if (contextObject != null) b.set("contextObject", mapper.valueToTree(contextObject));
        return b;
    }

    @Test
    void routePassesLiteralOverrideThrough() {
        // dataSourceOverrides 实际透传 → route 输出反映覆盖值（而非原数据）
        ObjectNode routeBody = body(Map.of("products", Map.of("mode", "value", "value",
            java.util.List.of(Map.of("name", "OVERRIDE")))), null);
        HttpResponse<String> resp = controller.route(routeBody);
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("<li>OVERRIDE</li>"), "覆盖值应渲染，实际: " + resp.body());
        assertFalse(resp.body().contains("<li>Hose</li>"), "原数据不应残留，实际: " + resp.body());
    }

    @Test
    void testablePreviewMethodPassesOverride() {
        String html = controller.preview("en", "home", null, null, Map.of(),
            Map.of("products", com.mckay.engine.datasource.DataSourceOverride.literal(
                java.util.List.of(Map.of("name", "OVERRIDE")))), null);
        assertNotNull(html);
        assertTrue(html.contains("<li>OVERRIDE</li>"), "覆盖值应渲染，实际: " + html);
    }
}