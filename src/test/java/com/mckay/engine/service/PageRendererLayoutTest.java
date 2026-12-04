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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PageLayout 整页布局 E2E：page 内容块 + layout 骨架（<site-header>/<Page/>/<site-footer>）
 * → 输出完整 <html> 文档，页面内容注入布局槽位，组件替换 + Liquid 正常。
 */
class PageRendererLayoutTest {
    private HttpServer server;
    private PageRenderer renderer;
    private CacheService cache;
    /** 可变 page-layout 载荷：测试改 layout templateCode 验证缓存失效。 */
    private final AtomicReference<String> layoutBody = new AtomicReference<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                + "\"pageTemplateCode\":\"<product-list category=\\\"fittings\\\"></product-list>\","
                + "\"dataSources\":[{\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\","
                + "\"fields\":[],\"filters\":[],\"sort\":[],\"pagination\":null,"
                + "\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}],"
                + "\"variables\":{}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/ui-components", exchange -> {
            byte[] body = ("{\"data\":["
                + "{\"componentId\":\"product-list\","
                + "\"templateCode\":\"{% for p in products %}<li>{{ p.name }}</li>{% endfor %}\","
                + "\"defaultVariables\":[]},"
                + "{\"componentId\":\"site-header\","
                + "\"templateCode\":\"<header class=\\\"site-hdr\\\">{{ brandName }}</header>\","
                + "\"defaultVariables\":[]},"
                + "{\"componentId\":\"site-footer\","
                + "\"templateCode\":\"<footer class=\\\"site-ftr\\\">{{ siteConfig.domain }}</footer>\","
                + "\"defaultVariables\":[]},"
                + "{\"componentId\":\"site-nav\","
                + "\"templateCode\":\"<nav class=\\\"site-nav\\\">menu</nav>\","
                + "\"defaultVariables\":[]},"
                + "{\"ComponentID\":\"SEOHeader\","
                + "\"templateCode\":\"<title>SEO TITLE</title><meta name=\\\"description\\\" content=\\\"d\\\">\","
                + "\"defaultVariables\":[]}"
                + "]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/products", exchange -> {
            byte[] body = "{\"data\":[{\"name\":\"Hose\"},{\"name\":\"Adapter\"}]}".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/page-layouts", exchange -> {
            byte[] body = layoutBody.get().getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/site-configs", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"sc1\",\"site\":\"demo-site\","
                + "\"defaultLocale\":\"en\",\"supportedLocales\":[\"en\"],"
                + "\"brandName\":\"Example Tech\",\"domain\":\"example.com\",\"seoTitle\":\"Example\"}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        layoutBody.set("{\"data\":[{\"documentId\":\"l1\",\"name\":\"demo-layout\",\"locale\":null,"
            + "\"default\":true,"
            + "\"templateCode\":\"<!DOCTYPE html><html lang=\\\"en\\\"><head><title>Example</title>"
            + "<seo-header></seo-header></head><body><site-header></site-header><Page/>"
            + "<site-footer></site-footer></body></html>\","
            + "\"dataSources\":[]}],\"meta\":{}}");
        String base = "http://localhost:" + server.getAddress().getPort();
        CollectionRegistry registry = new CollectionRegistry(Map.of(
            "page", "pages", "ui-component", "ui-components", "product", "products", "site-config", "site-configs"));
        SectionRegistry sections = new SectionRegistry(Map.of(
            "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "page-layout", Section.TEMPLATE,
            "product", Section.BUSINESS, "site-config", Section.SYSTEM));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        SiteConfigService scs = new SiteConfigService(client, sections, cache, new ObjectMapper());
        LayoutService layoutService = new LayoutService(client, sections, cache, new ObjectMapper());
        renderer = new PageRenderer(
            new StrapiDataService(client, sections, new ObjectMapper()),
            executor, new TemplateEngine(), cache, scs, layoutService); // 6 参构造（cache + siteConfig + layout）
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void rendersFullHtmlDocumentWrappingPageContent() {
        String html = renderer.render("en", "home", Map.of(), "demo-site");
        assertNotNull(html);
        assertTrue(html.toLowerCase().contains("<!doctype html>"), "应保留 DOCTYPE，实际: " + html);
        assertTrue(html.contains("<html"), "应含 <html> 骨架");
        assertTrue(html.contains("<head>"), "应含 <head>");
        assertTrue(html.contains("<body>"), "应含 <body>");
    }

    @Test
    void pageContentInjectedIntoPageSlotBetweenHeaderAndFooter() {
        String html = renderer.render("en", "home", Map.of(), "demo-site");
        assertNotNull(html);
        // 页面内容块（已渲染的 product-list）注入 <Page/> 槽位
        assertTrue(html.contains("<li>Hose</li>"), "页面产品列表应渲染，实际: " + html);
        assertTrue(html.contains("<li>Adapter</li>"), "页面产品列表应渲染，实际: " + html);
        // 布局组件替换：site-header/site-footer 组件模板已展开
        assertTrue(html.contains("site-hdr"), "site-header 组件应替换，实际: " + html);
        assertTrue(html.contains("site-ftr"), "site-footer 组件应替换，实际: " + html);
        // 槽位 token 已被页面内容替换，不留残留
        assertFalse(html.contains("__Example_PAGE_SLOT__"), "PAGE_SLOT_TOKEN 应被页面内容替换掉，实际: " + html);
    }

    @Test
    void pageContentNotDoubleLiquidRendered() {
        // 页面内容块已由 body-fragment render 完成 Liquid 渲染，注入布局后不应再渲染原始模板语法。
        String html = renderer.render("en", "home", Map.of(), "demo-site");
        assertNotNull(html);
        assertFalse(html.contains("{% for"), "页面模板的 Liquid 标签不应以原始形式残留，实际: " + html);
        assertFalse(html.contains("{{ p.name }}"), "页面模板变量不应二次渲染残留，实际: " + html);
        // 且产品列表只渲染一次（Hose/Adapter 各一）
        assertEquals(1, countOccurrences(html, "<li>Hose</li>"), "Hose 应只渲染一次，实际: " + html);
    }

    @Test
    void changedLayoutTemplateCodeInvalidatesPageCache() {
        // 布局 templateCode 变化 → layoutVersion 不同 → 缓存 key 不同 → 第二次 render 重新渲染新布局。
        String first = renderer.render("en", "home", Map.of(), "demo-site");
        assertNotNull(first);
        assertTrue(first.contains("site-hdr"), "首版布局应含 site-header 组件，实际: " + first);

        // 换布局 templateCode（site-header → site-nav）+ 清 layout 缓存 → 重读新布局
        layoutBody.set("{\"data\":[{\"documentId\":\"l1\",\"name\":\"demo-layout\",\"locale\":null,"
            + "\"default\":true,"
            + "\"templateCode\":\"<html><body><site-nav></site-nav><Page/><site-footer></site-footer></body></html>\","
            + "\"dataSources\":[]}],\"meta\":{}}");
        // 布局缓存 key="page-layouts"：清掉让 LayoutService 重读新 payload
        cache.deleteByPrefix("page-layouts");

        String second = renderer.render("en", "home", Map.of(), "demo-site");
        assertNotNull(second);
        assertTrue(second.contains("site-nav"), "布局变更后应渲染新布局组件 site-nav，实际: " + second);
        assertFalse(second.contains("site-hdr"), "旧布局组件 site-header 不应残留，实际: " + second);
    }

    @Test
    void fallbackFromUiComponentsRendersFullDocumentWhenPageLayoutMissing() {
        // legacy 模式：page-layout 集合为空（404 → 空）→ 引擎回退从 ui-components（SiteHeader/SiteFooter/
        // SEOHeader）组装整页骨架 → 仍输出完整 <html> 文档，组件替换 + 页面内容注入正常（不再内容块直出）。
        layoutBody.set("{\"data\":[],\"meta\":{}}");
        cache.deleteByPrefix("page-layouts"); // 让 LayoutService 重读空列表 → 触发 ui-components 回退
        String html = renderer.render("en", "home", Map.of(), "demo-site");
        assertNotNull(html);
        assertTrue(html.toLowerCase().contains("<html"), "回退骨架应输出 <html>, 实际: " + html);
        assertTrue(html.contains("<body>"), "应含 <body>");
        // 回退骨架的组件标签被展开：site-header（body 前部）、site-footer（body 后部）、SEOHeader（head）
        assertTrue(html.contains("site-hdr"), "site-header 组件应经回退骨架替换, 实际: " + html);
        assertTrue(html.contains("site-ftr"), "site-footer 组件应经回退骨架替换, 实际: " + html);
        assertTrue(html.contains("SEO TITLE"), "SEOHeader 组件应进 <head> 并替换, 实际: " + html);
        // 页面内容块注入 <page/> 槽位，token 不残留
        assertTrue(html.contains("<li>Hose</li>"), "页面内容应注入槽位, 实际: " + html);
        assertFalse(html.contains("__Example_PAGE_SLOT__"), "PAGE_SLOT_TOKEN 不应残留, 实际: " + html);
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0, idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) != -1) {
            count++;
            idx += needle.length();
        }
        return count;
    }
}