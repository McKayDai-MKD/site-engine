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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.micronaut.http.HttpRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 多租户：Host 解析 site → 不同 site 渲染不同 site-config（全链路集成测试）。 */
class PageControllerMultiTenantTest {

    private HttpServer server;
    private PageController controller;
    private SiteResolver resolver;

    @BeforeEach void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        // site-configs：按 ?filters[site][$eq]= 区分 hose / adapter（不同 site 不同 brandName + domain）
        server.createContext("/api/site-configs", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            boolean adapter = query != null && query.contains("adapter");
            String site = adapter ? "adapter" : "hose";
            String brand = adapter ? "AdapterCo" : "HoseCo";
            String domain = adapter ? "adapter.mk-service.cn" : "hose.mk-service.cn";
            byte[] body = ("{\"data\":[{\"site\":\"" + site + "\",\"defaultLocale\":\"en\","
                + "\"supportedLocales\":[\"en\"],\"brandName\":\"" + brand + "\",\"domain\":\"" + domain + "\"}]}")
                .getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        // pages：home 模板引用 {{ siteConfig.brandName }}（由 PageRenderer 从 site-config 注入）
        server.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                + "\"page_template_code\":\"<h1>{{ siteConfig.brandName }}</h1>\","
                + "\"dataSources\":[],\"variables\":{}}]}").getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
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
        CollectionRegistry registry = new CollectionRegistry(Map.of("product", "products", "page", "pages",
            "ui-component", "ui-components"));
        SectionRegistry sections = new SectionRegistry(Map.of("page", Section.TEMPLATE, "ui-component", Section.TEMPLATE,
            "product", Section.BUSINESS, "site-config", Section.SYSTEM));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        ObjectMapper mapper = new ObjectMapper();
        SiteConfigService siteConfigService = new SiteConfigService(client, sections,
            new CacheService(new InMemoryCache(), mapper, 300), mapper);
        // 带 HTML 缓存 + siteConfig（PageRenderer 5 参构造）：site-config 注入 siteConfig.brandName，
        // 且缓存 key 按 site 隔离（html:en:home:site=hose vs site=adapter），hose/adapter 不串。
        PageRenderer renderer = new PageRenderer(new StrapiDataService(client, sections, mapper),
            executor, new TemplateEngine(),
            new CacheService(new InMemoryCache(), mapper, 300), siteConfigService);
        resolver = SiteResolver.composite(SiteResolver.host("mk-service.cn"), SiteResolver.fixed(""));
        controller = new PageController(renderer, null, "", new DeviceService(), siteConfigService, resolver);
    }

    @AfterEach void tearDown() { server.stop(0); }

    @Test void resolvesSiteFromHostAndDefaultsToFixed() {
        SiteResolver composite = SiteResolver.composite(
            SiteResolver.host("mk-service.cn"), SiteResolver.fixed("demo-site"));
        assertEquals("hose", composite.resolve(HttpRequest.GET("/en/home")
            .headers(h -> h.add("Host", "hose.mk-service.cn"))));
        assertEquals("demo-site", composite.resolve(HttpRequest.GET("/en/home")
            .headers(h -> h.add("Host", "example.com"))));
    }

    /** 全链路：Host → SiteResolver → site → PageRenderer → site-config 注入 → 渲染各自 brandName。 */
    @Test
    void differentHostRendersDifferentSiteConfig() {
        // 解析 Host → site
        String hoseSite = resolver.resolve(HttpRequest.GET("/en/home")
            .headers(h -> h.add("Host", "hose.mk-service.cn")));
        String adapterSite = resolver.resolve(HttpRequest.GET("/en/home")
            .headers(h -> h.add("Host", "adapter.mk-service.cn")));
        assertEquals("hose", hoseSite);
        assertEquals("adapter", adapterSite);

        // 渲染：hose 引 hose site-config
        String hoseHtml = controller.renderPage("en", "home", Map.of(), hoseSite);
        assertTrue(hoseHtml.contains("HoseCo"),
            "hose Host 应渲染 site-config brandName=HoseCo，实际: " + hoseHtml);
        assertFalse(hoseHtml.contains("AdapterCo"));

        // 渲染：adapter 引 adapter site-config（缓存 key 按 site 隔离，不串）
        String adapterHtml = controller.renderPage("en", "home", Map.of(), adapterSite);
        assertTrue(adapterHtml.contains("AdapterCo"),
            "adapter Host 应渲染 site-config brandName=AdapterCo，实际: " + adapterHtml);
        assertFalse(adapterHtml.contains("HoseCo"));
    }
}