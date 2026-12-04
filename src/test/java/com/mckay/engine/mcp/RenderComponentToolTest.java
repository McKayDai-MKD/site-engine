package com.mckay.engine.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.mcp.tools.RenderComponentTool;
import com.mckay.engine.render.TemplateEngine;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.mckay.engine.service.StrapiDataService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** site_render_component：用 variable 渲染组件模板。 */
class RenderComponentToolTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private RenderComponentTool tool;

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        // ui-components 返回一个 product-card 组件模板
        server.createContext("/api/ui-components", exchange -> {
            String body = "{\"data\":[{\"documentId\":\"c1\",\"componentId\":\"product-card\","
                + "\"templateCode\":\"<div class=\\\"card\\\">{{ title }}: {{ count }}</div>\","
                + "\"defaultVariables\":[]}]}";
            byte[] bytes = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        SectionRegistry sections = new SectionRegistry(Map.of("ui-component", Section.TEMPLATE));
        StrapiClient client = new StrapiClient(base, "test-token");
        StrapiDataService dataService = new StrapiDataService(client, sections, mapper);
        tool = new RenderComponentTool(dataService, new TemplateEngine());
    }

    @AfterEach void stop() { server.stop(0); }

    @Test void rendersComponentWithVariables() {
        ObjectNode args = mapper.createObjectNode();
        args.put("locale", "en");
        args.put("componentId", "product-card");
        args.set("variables", mapper.createObjectNode()
            .put("title", "Hose")
            .put("count", 3));

        JsonNode result = tool.call(args);
        String html = result.path("html").asText();
        assertTrue(html.contains("Hose"), "应渲染变量 title，实际: " + html);
        assertTrue(html.contains("3"), "应渲染变量 count，实际: " + html);
    }

    @Test void unknownComponentReturnsError() {
        ObjectNode args = mapper.createObjectNode();
        args.put("locale", "en");
        args.put("componentId", "missing-component");

        JsonNode result = tool.call(args);
        assertEquals("error", result.path("status").asText());
    }
}