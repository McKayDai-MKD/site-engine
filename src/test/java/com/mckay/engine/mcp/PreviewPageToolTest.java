package com.mckay.engine.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mckay.engine.datasource.CollectionRegistry;
import com.mckay.engine.datasource.DataSourceExecutor;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.datasource.StrapiQueryBuilder;
import com.mckay.engine.mcp.tools.PreviewPageTool;
import com.mckay.engine.render.TemplateEngine;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.mckay.engine.service.PageRenderer;
import com.mckay.engine.service.StrapiDataService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** site_preview_page：渲染页面（mock Strapi），fresh 不读缓存。 */
class PreviewPageToolTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private PreviewPageTool tool;

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            String q = exchange.getRequestURI().getQuery();
            String body;
            if (q != null && q.contains("missing")) {
                body = "{\"data\":[]}";
            } else {
                body = "{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                    + "\"page_template_code\":\"<b>{{ Title }}</b>\","
                    + "\"dataSources\":[],\"variables\":{\"Title\":\"Preview\"}}]}";
            }
            byte[] bytes = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/api/ui-components", exchange -> {
            byte[] bytes = "{\"data\":[]}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        CollectionRegistry registry = new CollectionRegistry(Map.of("product", "products", "page", "pages", "ui-component", "ui-components"));
        SectionRegistry sections = new SectionRegistry(Map.of("page", Section.TEMPLATE, "ui-component", Section.TEMPLATE, "product", Section.BUSINESS));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        PageRenderer renderer = new PageRenderer(new StrapiDataService(client, sections, mapper), executor, new TemplateEngine());
        tool = new PreviewPageTool(renderer);
    }

    @AfterEach void stop() { server.stop(0); }

    @Test void previewRendersPageHtml() {
        ObjectNode args = mapper.createObjectNode();
        args.put("locale", "en");
        args.put("slug", "home");

        JsonNode result = tool.call(args);
        assertEquals(false, result.path("missing").asBoolean());
        assertTrue(result.path("html").asText().contains("<b>Preview</b>"));
    }

    @Test void previewMissingPageReturnsMissingTrue() {
        ObjectNode args = mapper.createObjectNode();
        args.put("locale", "en");
        args.put("slug", "missing");

        JsonNode result = tool.call(args);
        assertEquals(true, result.path("missing").asBoolean());
    }
}