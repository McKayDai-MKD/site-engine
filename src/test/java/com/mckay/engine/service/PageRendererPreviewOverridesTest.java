package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.datasource.CollectionRegistry;
import com.mckay.engine.datasource.DataSourceExecutor;
import com.mckay.engine.datasource.LegacyDataSourceParser;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §6.4 renderPreview 的 dataSourceOverrides / contextObject 支持（TDD 本任务）。
 *
 * - dataSourceOverrides：按 referenceIdentitySymbol 覆盖 DataSource 结果。
 *   支持字面值（mode 缺省 → 直接作为变量值）与选择器（pick/latest/random）。
 * - contextObject：注入 variables（模拟 FromVariable 当前对象），使 FROM_VARIABLE 数据源 filter 可解析。
 */
class PageRendererPreviewOverridesTest {
    private HttpServer server;
    private PageRenderer renderer;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\",\"pageTemplateCode\":\"<page></page>\","
                + "\"dataSources\":["
                + "{\"id\":2,\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\","
                + "\"fields\":[{\"fieldName\":\"name\"}],\"filters\":[],\"sort\":[],\"pagination\":null,"
                + "\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null},"
                // FROM_VARIABLE 数据源：filter 引用 ${product.Category} → 需 contextObject 注入才能解析
                + "{\"id\":3,\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\","
                + "\"fields\":[{\"fieldName\":\"name\"}],"
                + "\"filters\":[{\"field\":\"category\",\"operator\":\"eq\",\"valueSource\":\"FROM_VARIABLE\","
                + "\"variableExpression\":\"product.Category\"}],\"sort\":[],\"pagination\":null,"
                + "\"referenceIdentitySymbol\":\"current\",\"currentObjectId\":null}"
                + "],\"variables\":{}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/ui-components", exchange -> {
            byte[] body = ("{\"data\":[{\"componentId\":\"page\",\"templateCode\":"
                + "\"{% for p in products %}<li>{{ p.name }}</li>{% endfor %}|"
                + "{% for c in current %}<span>{{ c.name }}</span>{% endfor %}\",\"defaultVariables\":[]}]}")
                .getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/products", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String q = exchange.getRequestURI().getQuery();
            String body;
            if ("/api/products/".equals(path) || path.matches(".*/api/products/[^/]+")) {
                // SINGLE_OBJECT documentId 路径（contextObject 设计形态解析用）
                body = "{\"data\":{\"documentId\":\"p-1\",\"name\":\"Fitting\",\"category\":\"fittings\"}}";
            } else if (q != null && q.contains("[$eq]=fittings")) {
                // FROM_VARIABLE filter 已解析（builder 拼出 filters[category][$eq]=fittings）→ 只返回 fittings 产品
                body = "{\"data\":[{\"documentId\":\"p-2\",\"name\":\"Adapter\",\"category\":\"fittings\"}]}";
            } else {
                body = "{\"data\":[{\"documentId\":\"p-1\",\"name\":\"Hose\",\"category\":\"hoses\"},"
                    + "{\"documentId\":\"p-2\",\"name\":\"Adapter\",\"category\":\"fittings\"}]}";
            }
            byte[] bytes = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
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
        renderer = new PageRenderer(
            new StrapiDataService(client, sections, new ObjectMapper(),
                new LegacyDataSourceParser(registry)),
            executor, new TemplateEngine());
    }

    @AfterEach
    void stop() { server.stop(0); }

    private String preview(Map<String, Object> overrides, Map<String, Object> contextObject) {
        return renderer.renderPreview("en", "home", Map.of(), null, null, overrides, contextObject);
    }

    @Test
    void baselinePreviewUnchangedWithoutOverrides() {
        // 无 overrides → 行为与旧 renderPreview 完全一致（全量数据直出）
        String html = preview(null, null);
        assertNotNull(html);
        assertTrue(html.contains("<li>Hose</li>"));
        assertTrue(html.contains("<li>Adapter</li>"));
    }

    @Test
    void literalOverrideReplacesDataSourceResult() {
        // mode 缺省 → 字面值直接绑定到 symbol，覆盖 DataSource 执行结果
        Map<String, Object> overrides = new HashMap<>();
        overrides.put("products", List.of(Map.of("name", "OVERRIDE")));
        String html = preview(overrides, null);
        assertTrue(html.contains("<li>OVERRIDE</li>"), "覆盖值应出现在输出，实际: " + html);
        assertFalse(html.contains("<li>Hose</li>"), "覆盖的 products 数据源不应再渲染 Hose");
        assertFalse(html.contains("<li>Adapter</li>"), "覆盖的 products 数据源不应再渲染 Adapter");
    }

    @Test
    void pickOverrideSelectsDocumentById() {
        Map<String, Object> overrides = new HashMap<>();
        overrides.put("products", Map.of("mode", "pick", "documentId", "p-2"));
        String html = preview(overrides, null);
        assertTrue(html.contains("<li>Adapter</li>"), "pick 应选中 documentId=p-2 的条目，实际: " + html);
        assertFalse(html.contains("<li>Hose</li>"), "pick 不应包含其他条目");
    }

    @Test
    void latestOverrideTakesFirstLimitRecords() {
        Map<String, Object> overrides = new HashMap<>();
        overrides.put("products", Map.of("mode", "latest", "limit", 1));
        String html = preview(overrides, null);
        assertTrue(html.contains("<li>Hose</li>"), "latest=1 应取第一条 Hose，实际: " + html);
        assertFalse(html.contains("<li>Adapter</li>"), "latest=1 不应包含第二条");
    }

    @Test
    void contextObjectInjectsVariableForFromVariableFilter() {
        // contextObject 注入 product.Category → FROM_VARIABLE 数据源 filter 解析为 fittings → 只返回 Adapter
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("product", Map.of("Category", "fittings"));
        String html = preview(null, ctx);
        assertTrue(html.contains("<span>Adapter</span>"), "FROM_VARIABLE filter 应命中 fittings，实际: " + html);
        assertFalse(html.contains("<span>Hose</span>"), "Hose 不该出现在 current 数据源结果中");
    }
}