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

/** device context 注入 Liquid（§17.2 ③）：PageRenderer 把 device 变量传给模板分支。 */
class PageRendererDeviceTest {
    private HttpServer server;
    private PageRenderer renderer;

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/pages", exchange -> {
            // 模板分支 device.isMobile：移动端选 MOBILE，否则 DESKTOP。
            byte[] body = ("{\"data\":[{\"documentId\":\"p1\",\"slug\":\"home\","
                + "\"page_template_code\":\"{% if device.isMobile %}MOBILE{% else %}DESKTOP{% endif %}\","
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
        CollectionRegistry registry = new CollectionRegistry(Map.of("page", "pages", "ui-component", "ui-components"));
        SectionRegistry sections = new SectionRegistry(Map.of("page", Section.TEMPLATE, "ui-component", Section.TEMPLATE));
        StrapiClient client = new StrapiClient(base, "test-token");
        DataSourceExecutor executor = new DataSourceExecutor(registry, sections, new StrapiQueryBuilder(registry), client);
        renderer = new PageRenderer(new StrapiDataService(client, sections, new com.fasterxml.jackson.databind.ObjectMapper()),
            executor, new TemplateEngine());
    }

    @AfterEach void stop() { server.stop(0); }

    @Test void mobileDeviceContextDrivesLiquidBranch() {
        String html = renderer.render("en", "home", Map.of(), null, null,
            Map.of("isMobile", true, "isTablet", false, "isDesktop", false, "viewportClass", "is-mobile"));
        assertTrue(html.contains("MOBILE"), "device.isMobile=true → 模板走移动分支，实际: " + html);
        assertFalse(html.contains("DESKTOP"));
    }

    @Test void desktopDeviceContextDrivesLiquidBranch() {
        String html = renderer.render("en", "home", Map.of(), null, null,
            Map.of("isMobile", false, "isTablet", false, "isDesktop", true, "viewportClass", "is-desktop"));
        assertTrue(html.contains("DESKTOP"), "device.isDesktop=true → 模板走桌面分支，实际: " + html);
        assertFalse(html.contains("MOBILE"));
    }

    @Test void noDeviceContextDefaultsToDesktop() {
        // 无 deviceContext（现有 render 调用）→ 注入桌面默认，模板仍可正常渲染不崩。
        String html = renderer.render("en", "home", Map.of(), null);
        assertTrue(html.contains("DESKTOP"), "无 device 信息 → 桌面默认分支，实际: " + html);
    }
}