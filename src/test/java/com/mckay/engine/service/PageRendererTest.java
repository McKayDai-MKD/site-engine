package com.mckay.engine.service;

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

class PageRendererTest {
    private HttpServer server;
    private PageRenderer renderer;

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            String body;
            if (query != null && query.contains("legacydetail")) {
                // legacy 详情页：ApiMappingUrl 用 ${id}（FROM_QUERY_STRING filter qsKey="id"），
                // currentObjectId=null。itemSlug 需同时注入 variables["id"] 且 FROM_QUERY_STRING 回退 renderContext。
                body = "{\"data\":[{\"documentId\":\"pd\",\"slug\":\"legacydetail\","
                    + "\"page_template_code\":\"{{ result.data[0].Name }}\","
                    + "\"dataSources\":[{\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\","
                    + "\"fields\":[],\"filters\":[{\"field\":\"documentId\",\"operator\":\"eq\","
                    + "\"valueSource\":\"FROM_QUERY_STRING\",\"literalValue\":null,"
                    + "\"variableExpression\":null,\"queryStringKey\":\"id\"}],"
                    + "\"sort\":[],\"pagination\":null,"
                    + "\"referenceIdentitySymbolType\":\"SingleObject\","
                    + "\"referenceIdentitySymbol\":\"result\",\"currentObjectId\":null}],"
                    + "\"variables\":{}}]}";
            } else if (query != null && query.contains("detail")) {
                // 详情页：SINGLE_OBJECT dataSource（currentObjectId=${slug} 从 URL 末段解析）
                body = "{\"data\":[{\"documentId\":\"pd\",\"slug\":\"detail\","
                    + "\"page_template_code\":\"<p>{{ current.Name }}</p>\","
                    + "\"dataSources\":[{\"sourceType\":\"SINGLE_OBJECT\",\"collectionName\":\"product\","
                    + "\"fields\":[],\"filters\":[],\"sort\":[],\"pagination\":null,"
                    + "\"referenceIdentitySymbol\":\"current\",\"currentObjectId\":\"${slug}\"}],"
                    + "\"variables\":{}}]}";
            } else if (query != null && query.contains("nope")) {
                // 页面不存在 → Strapi 返回空 data（保持测试意图：页面不存在 → null）
                body = "{\"data\":[]}";
            } else if (query != null && query.contains("error")) {
                // 数据源指向 /api/error-collections（返回 500）→ 应降级为空集合而非 500
                body = "{\"data\":[{\"documentId\":\"p2\",\"slug\":\"error\","
                    + "\"page_template_code\":\"<product-list></product-list>\","
                    + "\"dataSources\":[{\"sourceType\":\"COLLECTION\",\"collectionName\":\"error-collection\","
                    + "\"fields\":[],\"filters\":[],\"sort\":[],\"pagination\":{\"start\":null,\"limit\":null},"
                    + "\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}],"
                    + "\"variables\":{}}]}";
            } else if (query != null && query.contains("conf")) {
                // 配置错误：dataSource 指向 TEMPLATE§ 集合 page → 门控抛 IllegalArgumentException → 应降级空块
                body = "{\"data\":[{\"documentId\":\"p3\",\"slug\":\"conf\","
                    + "\"page_template_code\":\"<product-list></product-list>\","
                    + "\"dataSources\":[{\"sourceType\":\"COLLECTION\",\"collectionName\":\"page\","
                    + "\"fields\":[],\"filters\":[],\"sort\":[],\"pagination\":null,"
                    + "\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}],"
                    + "\"variables\":{}}]}";
            } else {
                body = "{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                    + "\"page_template_code\":\"<product-list category=\\\"fittings\\\"></product-list>\","
                    + "\"dataSources\":[{\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\","
                    + "\"fields\":[],\"filters\":[],\"sort\":[],\"pagination\":{\"start\":null,\"limit\":null},"
                    + "\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}],"
                    + "\"variables\":{}}]}";
            }
            byte[] bytes = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/api/ui-components", exchange -> {
            byte[] body = ("{\"data\":[{\"componentId\":\"product-list\","
                + "\"templateCode\":\"{% for p in products %}<li>{{ p.Name }}</li>{% endfor %}\","
                + "\"defaultVariables\":[]}]}").getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/products", exchange -> {
            String q = exchange.getRequestURI().getQuery();
            boolean filtered = q != null && q.contains("documentId") && q.contains("DETAILID");
            String body = filtered ? "{\"data\":[{\"Name\":\"DetailMatch\"}]}"
                : "{\"data\":[{\"Name\":\"Hose\"},{\"Name\":\"Adapter\"}]}";
            byte[] bytes = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        // SINGLE_OBJECT 详情端点：/api/products/{documentId}
        server.createContext("/api/products/", exchange -> {
            byte[] body = "{\"data\":{\"Name\":\"DetailX\",\"documentId\":\"DETAILID\"}}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/error-collections", exchange -> {
            // 数据源失败场景：Strapi 挂/超时返回 500
            byte[] body = "{}".getBytes();
            exchange.sendResponseHeaders(500, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        CollectionRegistry registry = new CollectionRegistry(Map.of("product", "products", "page", "pages",
            "ui-component", "ui-components", "error-collection", "error-collections"));
        SectionRegistry sections = new SectionRegistry(Map.of("page", Section.TEMPLATE, "ui-component", Section.TEMPLATE,
            "product", Section.BUSINESS, "error-collection", Section.BUSINESS));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        renderer = new PageRenderer(new StrapiDataService(client, sections, new com.fasterxml.jackson.databind.ObjectMapper()),
            executor, new TemplateEngine());
    }

    @AfterEach void stop() { server.stop(0); }

    @Test void rendersPageEndToEnd() {
        String html = renderer.render("en", "home", Map.of(), null);
        assertNotNull(html);
        assertTrue(html.contains("<li>Hose</li>"));
        assertTrue(html.contains("<li>Adapter</li>"));
    }

    @Test void missingPageReturnsNull() {
        assertNull(renderer.render("en", "nope", Map.of(), null));
    }

    @Test void dataSourceFailureDegradesToEmptyBlock() {
        // dataSource 指向 500 端点：render 不抛异常，products 降级为空集合 → 模板空块
        String html = renderer.render("en", "error", Map.of(), null);
        assertNotNull(html);
        assertFalse(html.contains("<li>"));
    }

    @Test void dataSourceConfigErrorDegradesToEmptyBlock() {
        // dataSource 指向 TEMPLATE§ 集合（page）→ 编译/门控 IllegalArgumentException → 不抛 500，降级空块
        String html = renderer.render("en", "conf", Map.of(), null);
        assertNotNull(html);
        assertFalse(html.contains("<li>"));
    }

    @Test void detailPageResolvesItemSlugIntoSingleObject() {
        // FromSlug：详情页 render 传 itemSlug → 注入 variables["slug"] → SINGLE_OBJECT 解析 currentObjectId。
        String html = renderer.render("en", "detail", Map.of(), null, "DETAILID");
        assertNotNull(html);
        assertTrue(html.contains("DetailX"),
            "itemSlug 应注入 SINGLE_OBJECT 取数，渲染当前条目，实际: " + html);
    }

    @Test void legacyDetailResolvesIdInQueryStringFilter() {
        // legacy：ApiMappingUrl 用 ${id} → FROM_QUERY_STRING filter（qsKey="id"），currentObjectId=null。
        // itemSlug 须注入 variables["id"]，且 FROM_QUERY_STRING 缺 queryParam 时回退 renderContext 才能解析。
        String html = renderer.render("en", "legacydetail", Map.of(), null, "DETAILID");
        assertNotNull(html);
        assertTrue(html.contains("DetailMatch"),
            "${id} 应解析为 itemSlug(documentId) 取数，且 SingleObject 绑定原始 {data:[...]} 使 result.data[0] 可渲染，实际: " + html);
        assertFalse(html.contains("Hose"), "filter 未解析 → 未过滤，实际: " + html);
    }
}
