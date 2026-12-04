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

class PageRendererStructuredTest {
    private HttpServer server;
    private PageRenderer renderer;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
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
        server.createContext("/api/ui-components", exchange -> {
            byte[] body = ("{\"data\":[{\"componentId\":\"product-list\","
                + "\"templateCode\":\"{% for p in products %}<li>{{ p.name }}</li>{% endfor %}\","
                + "\"defaultVariables\":[]}]}").getBytes();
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

    @Test
    void rendersStructuredDataSourceLoop() {
        String html = renderer.render("en", "home", Map.of(), null);
        assertNotNull(html);
        assertTrue(html.contains("<li>Hose</li>"));
        assertTrue(html.contains("<li>Adapter</li>"));
    }
}
