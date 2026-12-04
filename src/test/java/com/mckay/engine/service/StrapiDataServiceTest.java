package com.mckay.engine.service;

import com.mckay.engine.datasource.CollectionRegistry;
import com.mckay.engine.datasource.DataSource;
import com.mckay.engine.datasource.LegacyDataSourceParser;
import com.mckay.engine.datasource.SourceType;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.Page;
import com.mckay.engine.model.UiComponent;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class StrapiDataServiceTest {
    private HttpServer server;
    private SectionRegistry sections;
    private StrapiDataService dataService;
    private final AtomicReference<String> lastPagesQuery = new AtomicReference<>();
    private final AtomicReference<String> lastUiComponentsQuery = new AtomicReference<>();

    @BeforeEach void start() throws IOException {
        sections = new SectionRegistry(Map.of("page", Section.TEMPLATE, "ui-component", Section.TEMPLATE,
            "product", Section.BUSINESS));
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            lastPagesQuery.set(exchange.getRequestURI().getRawQuery());
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                + "\"page_template_code\":\"<product-list></product-list>\","
                + "\"dataSources\":[{\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\","
                + "\"fields\":[],\"filters\":[],\"sort\":[],\"pagination\":{\"start\":null,\"limit\":null},"
                + "\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}],"
                + "\"variables\":{\"Title\":\"Home\",\"Flag\":true,\"Count\":3}}]}").getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/ui-components", exchange -> {
            lastUiComponentsQuery.set(exchange.getRequestURI().getRawQuery());
            byte[] body = ("{\"data\":[{\"componentId\":\"SimpleBanner\","
                + "\"templateCode\":\"<div>{{ title }}</div>\","
                + "\"defaultVariables\":[{\"propertyName\":\"title\",\"propertyValue\":\"default\"}]}]}").getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        dataService = new StrapiDataService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            sections, new com.fasterxml.jackson.databind.ObjectMapper());
    }

    @AfterEach void stop() { server.stop(0); }

    @Test void getPageReturnsPageWithStructuredDataSources() {
        Page page = dataService.getPage("en", "home");
        assertNotNull(page);
        assertEquals("home", page.slug());
        assertEquals("<product-list></product-list>", page.pageTemplateCode());
        assertEquals(1, page.dataSources().size());
        DataSource ds = page.dataSources().get(0);
        assertEquals(SourceType.COLLECTION, ds.sourceType());
        assertEquals("product", ds.collectionName());
        assertEquals("products", ds.referenceIdentitySymbol());
        assertEquals("Home", page.variables().get("Title"));
    }

    @Test void getUiComponentsReturnsComponentMap() {
        Map<String, UiComponent> comps = dataService.getUiComponents("en");
        assertTrue(comps.containsKey("SimpleBanner"));
        assertEquals("<div>{{ title }}</div>", comps.get("SimpleBanner").templateCode());
        assertEquals("default", comps.get("SimpleBanner").defaultVariables().get(0).propertyValue());
    }

    @Test void rejectsReadingNonTemplateCollection() {
        assertThrows(IllegalArgumentException.class, () -> dataService.assertTemplateSection("product"));
    }

    @Test void encodesSlugAndLocaleInPageQuery() {
        Page page = dataService.getPage("zh Hans", "home & garden");
        assertNotNull(page);
        String q = lastPagesQuery.get();
        assertNotNull(q);
        assertTrue(q.contains("filters[slug][$eq]=home%20%26%20garden"),
            "slug with space/& must be URL-encoded, got: " + q);
        assertTrue(q.contains("locale=zh%20Hans"), "locale must be URL-encoded, got: " + q);
    }

    @Test
    void getPageUsesConfiguredUppercaseSlugAndDatasourcesFields() {
        // legacy Strapi 字段全大写驼峰（Slug/DataSources），site-strapi 用小写。
        // 通过带字段名的构造器注入大写字段名 → 查询串用大写。
        StrapiDataService legacyService = new StrapiDataService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            sections, new com.fasterxml.jackson.databind.ObjectMapper(), "Slug", "DataSources");
        legacyService.getPage("en", "home");
        String q = lastPagesQuery.get();
        assertNotNull(q);
        assertTrue(q.contains("filters[Slug][$eq]=home"),
            "legacy 大写 slug filter，got: " + q);
        assertTrue(q.contains("populate[DataSources][populate]=*"),
            "legacy 大写 DataSources populate，got: " + q);
    }

    @Test
    void getPageDefaultsToLowercaseSlugAndDatasourcesFields() {
        // 默认小写（site-strapi 兼容），不破坏现有行为。
        dataService.getPage("en", "home");
        String q = lastPagesQuery.get();
        assertNotNull(q);
        assertTrue(q.contains("filters[slug][$eq]=home"), "默认小写 slug，got: " + q);
        assertTrue(q.contains("populate[dataSources][populate]=*"), "默认小写 dataSources，got: " + q);
    }

    @Test void encodesLocaleInUiComponentsQuery() {
        Map<String, UiComponent> comps = dataService.getUiComponents("zh Hans");
        assertNotNull(comps);
        String q = lastUiComponentsQuery.get();
        assertNotNull(q);
        assertTrue(q.contains("locale=zh%20Hans"), "locale must be URL-encoded, got: " + q);
    }

    @Test void variablesRetainNativeTypes() {
        Page page = dataService.getPage("en", "home");
        assertNotNull(page);
        Object flag = page.variables().get("Flag");
        assertTrue(flag instanceof Boolean);
        assertEquals(Boolean.TRUE, flag);
        Object count = page.variables().get("Count");
        assertTrue(count instanceof Long);
        assertEquals(3L, count);
    }

    @Test
    void parsesLegacyApiMappingUrlDataSource() throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress(0), 0);
        s.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                + "\"page_template_code\":\"<b>{{ Title }}</b>\","
                + "\"dataSources\":[{\"api_mapping_url\":\"/api/material-centers?populate=*&locale=zh-CN\","
                + "\"reference_identity_symbol\":\"downloads\",\"type\":\"Collection\"}],"
                + "\"variables\":{\"Title\":\"Home\"}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.start();
        try {
            CollectionRegistry reg = new CollectionRegistry(Map.of(
                "page", "pages", "ui-component", "ui-components", "material-center", "material-centers"));
            SectionRegistry sec = new SectionRegistry(Map.of(
                "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "material-center", Section.BUSINESS));
            StrapiDataService svc = new StrapiDataService(
                new StrapiClient("http://localhost:" + s.getAddress().getPort(), "test-token"),
                sec, new com.fasterxml.jackson.databind.ObjectMapper(),
                new LegacyDataSourceParser(reg));
            Page page = svc.getPage("en", "home");
            assertNotNull(page);
            assertEquals(1, page.dataSources().size());
            DataSource ds = page.dataSources().get(0);
            assertEquals(SourceType.COLLECTION, ds.sourceType());
            assertEquals("material-center", ds.collectionName());
            assertEquals("downloads", ds.referenceIdentitySymbol());
        } finally {
            s.stop(0);
        }
    }

    @Test
    void parsesMakeRandomDataSource() throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress(0), 0);
        s.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p2\",\"slug\":\"news\","
                + "\"page_template_code\":\"<b>News</b>\","
                + "\"dataSources\":[{\"api_mapping_url\":null,\"reference_identity_symbol\":\"randomStart\",\"type\":\"MakeRandom\"}],"
                + "\"variables\":{}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.start();
        try {
            CollectionRegistry reg = new CollectionRegistry(Map.of(
                "page", "pages", "ui-component", "ui-components"));
            SectionRegistry sec = new SectionRegistry(Map.of(
                "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE));
            StrapiDataService svc = new StrapiDataService(
                new StrapiClient("http://localhost:" + s.getAddress().getPort(), "test-token"),
                sec, new com.fasterxml.jackson.databind.ObjectMapper(),
                new LegacyDataSourceParser(reg));
            Page page = svc.getPage("en", "news");
            assertNotNull(page);
            assertEquals(1, page.dataSources().size());
            assertEquals(SourceType.MAKE_RANDOM, page.dataSources().get(0).sourceType());
            assertEquals("randomStart", page.dataSources().get(0).referenceIdentitySymbol());
        } finally {
            s.stop(0);
        }
    }

    @Test
    void readsZhjUppercaseCamelFields() throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress(0), 0);
        s.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"Slug\":\"home\","
                + "\"PageTemplateCode\":\"<b>{{ Title }}</b>\","
                + "\"Variables\":{\"Title\":\"Home\"},"
                + "\"DataSources\":["
                + "{\"ApiMappingUrl\":\"/api/material-centers?populate=*&locale=zh-CN\","
                + "\"ReferenceIdentitySymbol\":\"downloads\",\"Type\":\"Collection\"},"
                + "{\"ApiMappingUrl\":null,\"ReferenceIdentitySymbol\":\"randomStart\",\"Type\":\"MakeRandom\"}"
                + "]}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.createContext("/api/ui-components", exchange -> {
            byte[] body = ("{\"data\":[{\"ComponentID\":\"SimpleBanner\","
                + "\"TemplateCode\":\"<div>{{ title }}</div>\","
                + "\"Description\":\"banner\","
                + "\"DefaultVariables\":[{\"propertyName\":\"title\",\"propertyValue\":\"default\"}]}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.start();
        try {
            CollectionRegistry reg = new CollectionRegistry(Map.of(
                "page", "pages", "ui-component", "ui-components", "material-center", "material-centers"));
            SectionRegistry sec = new SectionRegistry(Map.of(
                "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "material-center", Section.BUSINESS));
            StrapiDataService svc = new StrapiDataService(
                new StrapiClient("http://localhost:" + s.getAddress().getPort(), "test-token"),
                sec, new com.fasterxml.jackson.databind.ObjectMapper(),
                new LegacyDataSourceParser(reg));
            Page page = svc.getPage("en", "home");
            assertNotNull(page);
            assertEquals("home", page.slug());
            assertEquals("<b>{{ Title }}</b>", page.pageTemplateCode());
            assertEquals("Home", page.variables().get("Title"));
            assertEquals(2, page.dataSources().size());
            assertEquals(SourceType.COLLECTION, page.dataSources().get(0).sourceType());
            assertEquals("material-center", page.dataSources().get(0).collectionName());
            assertEquals("downloads", page.dataSources().get(0).referenceIdentitySymbol());
            assertEquals(SourceType.MAKE_RANDOM, page.dataSources().get(1).sourceType());
            assertEquals("randomStart", page.dataSources().get(1).referenceIdentitySymbol());
            Map<String, UiComponent> comps = svc.getUiComponents("en");
            assertTrue(comps.containsKey("SimpleBanner"));
            assertEquals("<div>{{ title }}</div>", comps.get("SimpleBanner").templateCode());
            assertEquals(1, comps.get("SimpleBanner").defaultVariables().size());
            assertEquals("default", comps.get("SimpleBanner").defaultVariables().get(0).propertyValue());
        } finally {
            s.stop(0);
        }
    }

    @Test
    void readsLowercaseCamelPageTemplateCode() throws IOException {
        // 引擎自有 Strapi（site-strapi）schema 用 lowercase-camel：pageTemplateCode
        HttpServer s = HttpServer.create(new InetSocketAddress(0), 0);
        s.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                + "\"pageTemplateCode\":\"<b>{{ Title }}</b>\","
                + "\"dataSources\":[],\"variables\":{\"Title\":\"Home\"}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.start();
        try {
            CollectionRegistry reg = new CollectionRegistry(Map.of(
                "page", "pages", "ui-component", "ui-components"));
            SectionRegistry sec = new SectionRegistry(Map.of(
                "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE));
            StrapiDataService svc = new StrapiDataService(
                new StrapiClient("http://localhost:" + s.getAddress().getPort(), "test-token"),
                sec, new com.fasterxml.jackson.databind.ObjectMapper(),
                new LegacyDataSourceParser(reg));
            Page page = svc.getPage("en", "home");
            assertNotNull(page);
            assertEquals("home", page.slug());
            assertEquals("<b>{{ Title }}</b>", page.pageTemplateCode());
            assertEquals("Home", page.variables().get("Title"));
        } finally {
            s.stop(0);
        }
    }

    @Test
    void parsesPopulatedStructuredDataSources() throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress(0), 0);
        s.createContext("/api/pages", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            assertTrue(query.contains("populate[dataSources][populate]=*"), "查询应含深层 populate（返回嵌套子组件）: " + query);
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                + "\"pageTemplateCode\":\"<product-list></product-list>\","
                + "\"dataSources\":[{\"id\":2,\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\","
                + "\"fields\":[{\"id\":9,\"fieldName\":\"name\",\"alias\":null}],"
                + "\"filters\":[],\"sort\":[],\"pagination\":null,"
                + "\"referenceIdentitySymbol\":\"products\",\"currentObjectId\":null}],"
                + "\"variables\":{}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.start();
        try {
            CollectionRegistry reg = new CollectionRegistry(Map.of(
                "page", "pages", "ui-component", "ui-components", "product", "products"));
            SectionRegistry sec = new SectionRegistry(Map.of(
                "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "product", Section.BUSINESS));
            StrapiDataService svc = new StrapiDataService(
                new StrapiClient("http://localhost:" + s.getAddress().getPort(), "test-token"),
                sec, new com.fasterxml.jackson.databind.ObjectMapper(),
                new LegacyDataSourceParser(reg));
            Page page = svc.getPage("en", "home");
            assertNotNull(page);
            assertEquals(1, page.dataSources().size());
            DataSource ds = page.dataSources().get(0);
            assertEquals(SourceType.COLLECTION, ds.sourceType());
            assertEquals("product", ds.collectionName());
            assertEquals("products", ds.referenceIdentitySymbol());
            assertEquals("name", ds.fields().get(0).fieldName());
        } finally {
            s.stop(0);
        }
    }

    @Test
    void dataSourcesNullFallsBackToLowercaseField() throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress(0), 0);
        s.createContext("/api/pages", exchange -> {
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"Slug\":\"home\","
                + "\"PageTemplateCode\":\"<b>Hi</b>\","
                + "\"DataSources\":null,"
                + "\"dataSources\":[{\"api_mapping_url\":\"/api/material-centers?populate=*&locale=zh-CN\","
                + "\"reference_identity_symbol\":\"downloads\",\"type\":\"Collection\"}],"
                + "\"variables\":{\"Title\":\"Home\"}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        s.start();
        try {
            CollectionRegistry reg = new CollectionRegistry(Map.of(
                "page", "pages", "ui-component", "ui-components", "material-center", "material-centers"));
            SectionRegistry sec = new SectionRegistry(Map.of(
                "page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "material-center", Section.BUSINESS));
            StrapiDataService svc = new StrapiDataService(
                new StrapiClient("http://localhost:" + s.getAddress().getPort(), "test-token"),
                sec, new com.fasterxml.jackson.databind.ObjectMapper(),
                new LegacyDataSourceParser(reg));
            Page page = svc.getPage("en", "home");
            assertNotNull(page);
            assertEquals(1, page.dataSources().size());
            assertEquals("material-center", page.dataSources().get(0).collectionName());
        } finally {
            s.stop(0);
        }
    }
}
