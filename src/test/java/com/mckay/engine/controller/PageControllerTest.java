package com.mckay.engine.controller;

import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.CollectionRegistry;
import com.mckay.engine.datasource.DataSourceExecutor;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.datasource.StrapiQueryBuilder;
import com.mckay.engine.render.TemplateEngine;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.mckay.engine.service.DeviceService;
import com.mckay.engine.service.PageRenderer;
import com.mckay.engine.service.SiteConfigService;
import com.mckay.engine.service.SiteResolver;
import com.mckay.engine.service.StrapiDataService;
import com.sun.net.httpserver.HttpServer;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PageControllerTest {
    private HttpServer server;
    private PageController controller;
    private PageRenderer renderer;
    private SiteConfigService siteConfigService;
    private PageController localeController;

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        // site-config：defaultLocale=en，supportedLocales=[en, zh-Hans]，供 locale 路由守卫/重定向测试
        server.createContext("/api/site-configs", exchange -> {
            byte[] body = ("{\"data\":[{\"site\":\"\",\"defaultLocale\":\"en\","
                + "\"supportedLocales\":[\"en\",\"zh-Hans\"]}]}").getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/pages", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            String body;
            if (query != null && query.contains("detail")) {
                // 详情页：itemSlug 注入 SINGLE_OBJECT 渲染当前条目
                body = ("{\"data\":[{\"documentId\":\"pd\",\"slug\":\"detail\","
                    + "\"page_template_code\":\"<p>{{ current.Name }}</p>\","
                    + "\"dataSources\":[{\"sourceType\":\"SINGLE_OBJECT\",\"collectionName\":\"product\","
                    + "\"fields\":[],\"filters\":[],\"sort\":[],\"pagination\":null,"
                    + "\"referenceIdentitySymbol\":\"current\",\"currentObjectId\":\"${slug}\"}],"
                    + "\"variables\":{}}]}");
            } else if (query != null && query.contains("missing")) {
                // 页面不存在 → Strapi 返回空 data
                body = "{\"data\":[]}";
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
        server.createContext("/api/products/", exchange -> {
            byte[] body = "{\"data\":{\"Name\":\"DetailX\",\"documentId\":\"DETAILID\"}}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        CollectionRegistry registry = new CollectionRegistry(Map.of("product", "products", "page", "pages", "ui-component", "ui-components"));
        SectionRegistry sections = new SectionRegistry(Map.of("page", Section.TEMPLATE, "ui-component", Section.TEMPLATE,
            "product", Section.BUSINESS, "site-config", Section.SYSTEM));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        renderer = new PageRenderer(new StrapiDataService(client, sections, new com.fasterxml.jackson.databind.ObjectMapper()),
            executor, new TemplateEngine());
        controller = new PageController(renderer);
        siteConfigService = new SiteConfigService(client, sections,
            new CacheService(new InMemoryCache(), new com.fasterxml.jackson.databind.ObjectMapper(), 300),
            new com.fasterxml.jackson.databind.ObjectMapper());
        localeController = new PageController(renderer, null, "", new DeviceService(), siteConfigService, null);
    }

    @AfterEach void stop() { server.stop(0); }

    @Test void renderPageReturnsHtml() {
        String html = controller.renderPage("en", "home", Map.of(), null);
        assertTrue(html.contains("<b>Welcome</b>"));
    }

    @Test void renderMissingPageReturnsNull() {
        assertNull(controller.renderPage("en", "missing", Map.of(), null));
    }

    @Test void homePageRouteReturns200Html() {
        HttpResponse<String> resp = controller.route("en", "home", HttpRequest.GET("/en/home"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("<b>Welcome</b>"));
    }

    @Test void missingPageRouteReturns404() {
        HttpResponse<String> resp = controller.route("en", "missing", HttpRequest.GET("/en/missing"));
        assertEquals(404, resp.getStatus().getCode());
    }

    @Test void detailPageRouteResolvesItemSlug() {
        // FromSlug 详情页：/en/detail/{itemSlug} → itemSlug 注入 SINGLE_OBJECT 渲染当前条目。
        HttpResponse<String> resp = controller.routeDetail("en", "detail", "DETAILID", HttpRequest.GET("/en/detail/DETAILID"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("DetailX"),
            "详情页 itemSlug 应解析 SINGLE_OBJECT 渲染当前条目，实际: " + resp.body());
    }

    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path tempDir;

    @Test
    void staticSnapshotServedBeforeDynamicRender() throws Exception {
        java.nio.file.Files.createDirectories(tempDir.resolve("en"));
        java.nio.file.Files.write(tempDir.resolve("en/snap.html"), "<h1>snapshot</h1>".getBytes());
        PageController ctrl = new PageController(renderer, new com.mckay.engine.service.StaticFileService(tempDir.toString()));
        // snap 页面：静态快照存在 → 直接返回快照，不走动态渲染（mock server 对 snap 无 page，若动态会 404）
        HttpResponse<String> resp = ctrl.route("en", "snap", HttpRequest.GET("/en/snap"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("snapshot"));
    }

    @Test
    void dynamicRenderWhenNoStaticSnapshot() {
        PageController ctrl = new PageController(renderer, new com.mckay.engine.service.StaticFileService(tempDir.toString()));
        HttpResponse<String> resp = ctrl.route("en", "home", HttpRequest.GET("/en/home"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("<b>Welcome</b>"));
    }

    @Test
    void staticSnapshotWinsOverDynamicRender() throws Exception {
        java.nio.file.Files.createDirectories(tempDir.resolve("en"));
        java.nio.file.Files.write(tempDir.resolve("en/home.html"), "<h1>snapshot-home</h1>".getBytes());
        PageController ctrl = new PageController(renderer, new com.mckay.engine.service.StaticFileService(tempDir.toString()));
        // en/home 既有快照也有可渲染的动态页（mock 返回 <b>Welcome</b>）→ 静态优先应返回快照
        HttpResponse<String> resp = ctrl.route("en", "home", HttpRequest.GET("/en/home"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("snapshot-home"));
        assertFalse(resp.body().contains("Welcome"));
    }

    @Test
    void staticSnapshotPathIsSiteScoped() throws Exception {
        // 多租户：site 非空 → 快照路径带 site 前缀 {site}/{locale}/{slug}.html；site 空 → 保持旧 {locale}/{slug}.html
        java.nio.file.Files.createDirectories(tempDir.resolve("abc/en"));
        java.nio.file.Files.write(tempDir.resolve("abc/en/home.html"), "<h1>site-snapshot</h1>".getBytes());
        java.nio.file.Files.createDirectories(tempDir.resolve("en"));
        java.nio.file.Files.write(tempDir.resolve("en/home.html"), "<h1>plain-snapshot</h1>".getBytes());
        com.mckay.engine.service.StaticFileService sfs = new com.mckay.engine.service.StaticFileService(tempDir.toString());

        // site 非空（resolver 命中）→ 应命中 abc/en/home.html，而不是跨站命中 en/home.html
        PageController siteCtrl = new PageController(renderer, sfs, "", new DeviceService(), null,
            SiteResolver.fixed("abc"));
        HttpResponse<String> resp = siteCtrl.route("en", "home", HttpRequest.GET("/en/home"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("site-snapshot"),
            "site 作用域快照应命中 abc/en/home.html，实际: " + resp.body());
        assertFalse(resp.body().contains("plain-snapshot"), "不得跨站命中未作用域快照");

        // site 空 → 保持旧路径 en/home.html（单站向后兼容）
        PageController plainCtrl = new PageController(renderer, sfs, "", new DeviceService(), null, null);
        HttpResponse<String> plainResp = plainCtrl.route("en", "home", HttpRequest.GET("/en/home"));
        assertTrue(plainResp.body().contains("plain-snapshot"),
            "site 空时应命中 en/home.html 旧路径，实际: " + plainResp.body());
    }

    @Test
    void queryParamsBypassStaticSnapshot() throws Exception {
        java.nio.file.Files.createDirectories(tempDir.resolve("en"));
        java.nio.file.Files.write(tempDir.resolve("en/home.html"), "<h1>snapshot-home</h1>".getBytes());
        PageController ctrl = new PageController(renderer, new com.mckay.engine.service.StaticFileService(tempDir.toString()));
        // 带 query 参数 → 跳过静态快照，走动态渲染（mock 返回 <b>Welcome</b>）
        HttpResponse<String> resp = ctrl.route("en", "home", HttpRequest.GET("/en/home?category=fittings"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("<b>Welcome</b>"));
    }

    // ===== 多语言路由（§10 增强）：根/仅 locale 重定向 + 不支持 locale 守卫 =====

    @Test
    void rootPathRedirectsToDefaultLocaleHome() {
        // GET / → 301 到 /{defaultLocale}/home（defaultLocale=en；Micronaut redirect → MOVED_PERMANENTLY）
        HttpResponse<String> resp = localeController.routeRoot(HttpRequest.GET("/"));
        assertEquals(301, resp.getStatus().getCode());
        assertEquals("/en/home", resp.getHeaders().get("Location"));
    }

    @Test
    void localeOnlyPathRedirectsToLocaleHome() {
        // GET /en（无 slug）→ 301 到 /en/home
        HttpResponse<String> resp = localeController.routeLocale("en", HttpRequest.GET("/en"));
        assertEquals(301, resp.getStatus().getCode());
        assertEquals("/en/home", resp.getHeaders().get("Location"));
    }

    @Test
    void unsupportedLocaleRouteReturns404() {
        // fr 不在 supportedLocales → 404，不渲染
        HttpResponse<String> resp = localeController.route("fr", "home", HttpRequest.GET("/fr/home"));
        assertEquals(404, resp.getStatus().getCode());
    }

    @Test
    void unsupportedLocaleOnlyReturns404() {
        HttpResponse<String> resp = localeController.routeLocale("fr", HttpRequest.GET("/fr"));
        assertEquals(404, resp.getStatus().getCode());
    }

    @Test
    void supportedLocaleRouteStillRenders() {
        // 守卫不得误伤受支持 locale
        HttpResponse<String> resp = localeController.route("en", "home", HttpRequest.GET("/en/home"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("<b>Welcome</b>"));
    }
}
