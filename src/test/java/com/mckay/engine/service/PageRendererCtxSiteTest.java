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
 * legacy SEO head 数据注入（ctx.site.SiteSEOConfig）：legacy 无 page-layout 集合，整页骨架由
 * LayoutService 从 ui-components 组装（SEOHeader → {@code <seoheader/>} 置于 head）。SEOHeader
 * 组件模板用 {{ctx.site.SiteSEOConfig.Title/MetaKeywords/MetaDescription}} 取 head 数据，数据源为
 * legacy `site-configuration` 单例（非 Example 的 site-configs 集合）。经 renderDocument 整页路径渲染。
 */
class PageRendererCtxSiteTest {
    private HttpServer server;
    private PageRenderer renderer;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                + "\"pageTemplateCode\":\"<div class=\\\"pub-banner\\\">hello legacy</div>\","
                + "\"dataSources\":[],\"variables\":{}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/ui-components", exchange -> {
            // legacy SEOHeader 组件模板：用 ctx.site.SiteSEOConfig 取 head 数据
            byte[] body = ("{\"data\":[{"
                + "\"ComponentID\":\"SEOHeader\","
                + "\"templateCode\":\"<title>{{ctx.site.SiteSEOConfig.Title}}</title>"
                + "<meta name=\\\"keywords\\\" content=\\\"{{ctx.site.SiteSEOConfig.MetaKeywords}}\\\">"
                + "<meta name=\\\"description\\\" content=\\\"{{ctx.site.SiteSEOConfig.MetaDescription}}\\\">\","
                + "\"defaultVariables\":[]}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        // legacy site-configuration 单例（populate[SiteSEOConfig]=true&locale=en）——真实载荷含元数据字段
        server.createContext("/api/site-configuration", exchange -> {
            byte[] body = ("{\"data\":{\"id\":1,\"documentId\":\"cbk1\","
                + "\"createdAt\":\"2025-10-11T11:51:49.649Z\",\"updatedAt\":\"2025-10-22T04:07:46.625Z\","
                + "\"publishedAt\":\"2025-10-22T04:07:46.378Z\",\"locale\":\"en\","
                + "\"SiteSEOConfig\":{\"id\":3,"
                + "\"Title\":\"Ningbo Laike Hydraulic Equipment Co., Ltd.\","
                + "\"MetaDescription\":\"Browse the website for more than 50,000 of the most special hydraulic pressures\","
                + "\"CanonicalUrlLink\":null,"
                + "\"MetaKeywords\":\"Ningbo Laike Hydraulic Equipment Co., Ltd.\"}}}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        CollectionRegistry registry = new CollectionRegistry(Map.of(
            "page", "pages", "ui-component", "ui-components", "page-layout", "page-layouts",
            "site-config", "site-configs"));
        SectionRegistry sections = new SectionRegistry(Map.of(
            "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "page-layout", Section.TEMPLATE,
            "site-config", Section.SYSTEM));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        CacheService cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        SiteConfigService scs = new SiteConfigService(client, sections, cache, new ObjectMapper());
        LayoutService layoutService = new LayoutService(client, sections, cache, new ObjectMapper());
        SiteConfigurationLegacyService legacy = new SiteConfigurationLegacyService(client, cache, new ObjectMapper());
        // 9 参 @Inject 构造：cache + siteConfig + layout + legacy。page-layout 集合缺失 → 回退 ui-components 组装。
        renderer = new PageRenderer(new StrapiDataService(client, sections, new ObjectMapper()),
            executor, new TemplateEngine(), cache, scs, 10, layoutService, null, legacy);
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void injectsCtxSiteSeoConfigIntoHeadTitle() {
        String html = renderer.render("en", "home", Map.of(), "legacy-site");
        assertNotNull(html);
        assertTrue(html.contains("<title>Ningbo Laike Hydraulic Equipment Co., Ltd.</title>"),
            "head title 应从 ctx.site.SiteSEOConfig 注入真实 legacy Title，实际: " + html);
        assertTrue(html.contains("content=\"Ningbo Laike Hydraulic Equipment Co., Ltd.\""),
            "MetaKeywords 应注入 head meta，实际: " + html);
        assertTrue(html.contains("content=\"Browse the website for more than 50,000 of the most special hydraulic pressures\""),
            "MetaDescription 应注入 head meta，实际: " + html);
    }
}