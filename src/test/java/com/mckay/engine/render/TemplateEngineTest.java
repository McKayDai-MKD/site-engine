package com.mckay.engine.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.RenderResult;
import com.mckay.engine.model.UiComponent;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.mckay.engine.service.FormService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TemplateEngineTest {
    private final TemplateEngine engine = new TemplateEngine();

    @Test void rendersPageWithComponentAndPageLevelLiquid() {
        String pageTemplate = "<html><body>"
            + "<product-list category=\"fittings\"></product-list>"
            + "{% for item in news %}<h2>{{ item.Title }}</h2>{% endfor %}"
            + "</body></html>";
        Map<String, UiComponent> components = Map.of("product-list",
            new UiComponent("product-list", "<div class=\"grid\">{{ category }}</div>"));
        Map<String, Object> variables = Map.of(
            "news", List.of(Map.of("Title", "A"), Map.of("Title", "B")));

        RenderResult result = engine.render(pageTemplate, components, variables);
        String html = result.html();
        assertTrue(html.contains("class=\"grid\""));
        assertTrue(html.contains("fittings"));
        assertTrue(html.contains("<h2>A</h2>"));
        assertTrue(html.contains("<h2>B</h2>"));
        assertFalse(html.contains("<html"));
    }

    @Test void rendersEmptyWhenLoopVariableMissing() {
        RenderResult result = engine.render("{% for item in items %}<p>{{ item }}</p>{% endfor %}",
            Map.of(), Map.of());
        assertFalse(result.html().contains("<p>"));
    }

    // ---- PageLayout 整页布局：renderDocument（两阶段渲染后半程）----

    @Test void renderDocumentProducesFullHtmlDocument() {
        // 整页布局模板（含 <!DOCTYPE>/<html>/<head>/<body>）→ 输出完整文档骨架。
        // 注：jsoup 输出规范化（坑 2）会把 DOCTYPE 小写化 + 缩进换行，断言用 lowercase 容忍。
        String layout = "<!DOCTYPE html><html lang=\"en\"><head><title>X</title></head>"
            + "<body><Page/></body></html>";
        RenderResult result = engine.renderDocument(layout, Map.of(), Map.of());
        String html = result.html();
        assertTrue(html.toLowerCase().contains("<!doctype html>"), "应保留 DOCTYPE，实际: " + html);
        assertTrue(html.contains("<html"), "应含 <html>");
        assertTrue(html.contains("<head>"), "应含 <head>");
        assertTrue(html.contains("<body>"), "应含 <body>");
    }

    @Test void renderDocumentReservesPageSlotToken() {
        // <Page/> 槽位 → PAGE_SLOT_TOKEN 注释（不残留原始 <page> 标签），供 PageRenderer 注入页面内容。
        String layout = "<html><head></head><body><Page/></body></html>";
        RenderResult result = engine.renderDocument(layout, Map.of(), Map.of());
        String html = result.html();
        assertTrue(html.contains(TemplateEngine.PAGE_SLOT_TOKEN),
            "应含 PAGE_SLOT_TOKEN 占位，实际: " + html);
        assertFalse(html.contains("<page>"), "不应残留原始 <page> 元素，实际: " + html);
    }

    @Test void renderDocumentReplacesComponentsInHeadAndBody() {
        // 组件替换作用于整份文档（head + body）：<seo-header>/<site-header> 被替换，Liquid 变量解析。
        Map<String, com.mckay.engine.model.UiComponent> components = Map.of(
            "site-header", new com.mckay.engine.model.UiComponent("site-header",
                "<header>{{ brandName }}</header>"));
        String layout = "<html><head><title>{{ siteConfig.seoTitle }}</title></head>"
            + "<body><site-header></site-header><Page/></body></html>";
        Map<String, Object> variables = Map.of(
            "brandName", "Example",
            "siteConfig", Map.of("seoTitle", "Example Page"));
        RenderResult result = engine.renderDocument(layout, components, variables);
        String html = result.html();
        // jsoup 输出规范化（缩进/换行）→ 用解析后节点文本断言，容忍空白。
        org.jsoup.nodes.Document out = org.jsoup.Jsoup.parse(html);
        assertEquals("Example", out.select("header").first().text(), "组件应替换 + Liquid 变量解析，实际: " + html);
        assertEquals("Example Page", out.select("title").first().text(), "<title> 的 Liquid 应解析，实际: " + html);
        assertFalse(html.contains("<site-header"), "组件标签应被替换移除，实际: " + html);
    }

    @Test void renderDocumentResolvesLayoutLiquidFromSiteConfig() {
        // 布局自身 Liquid（如 {{ siteConfig.brandName }}）在 <head>/<body> 均解析。
        String layout = "<html><head></head><body><span class=\"brand\">{{ siteConfig.brandName }}</span><Page/></body></html>";
        Map<String, Object> variables = Map.of("siteConfig", Map.of("brandName", "Example Tech"));
        RenderResult result = engine.renderDocument(layout, Map.of(), variables);
        assertTrue(result.html().contains("Example Tech"), "布局 Liquid 应解析，实际: " + result.html());
    }

    // ---- 自定义表单：<custom-form documentId=...> 经 FormService 渲染为表单 HTML ----

    private HttpServer formServer;
    private FormService formService;

    @BeforeEach
    void startFormServer() throws IOException {
        formServer = HttpServer.create(new InetSocketAddress(0), 0);
        formServer.createContext("/api/custom-forms/", exchange -> {
            boolean known = exchange.getRequestURI().getPath().endsWith("/FORM1");
            byte[] body = (known ? "{\"data\":{"
                + "\"documentId\":\"FORM1\",\"slug\":\"contact\",\"dataFormId\":\"custom-form-submission\","
                + "\"submitButtonText\":\"Send\",\"submittedSuccessMessage\":\"Thank you!\","
                + "\"fields\":[{\"name\":\"name\",\"label\":\"Name\",\"type\":\"Text\",\"required\":true,"
                + "\"ifEmptyErrorMessage\":\"Please enter your name\",\"dataFormFieldId\":\"name\"},"
                + "{\"name\":\"email\",\"label\":\"Email\",\"type\":\"Email\",\"required\":true,"
                + "\"ifEmptyErrorMessage\":\"Please enter your email\","
                + "\"ifFormatErrorMessage\":\"Please enter a valid email\","
                + "\"dataFormFieldId\":\"email\"}]}}"
                : "{\"data\":null}").getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        formServer.start();
        SectionRegistry business = new SectionRegistry(Map.of("custom-form", Section.BUSINESS));
        formService = new FormService(
            new StrapiClient("http://localhost:" + formServer.getAddress().getPort(), "test-token"),
            business, new CacheService(new InMemoryCache(), new ObjectMapper(), 300), new ObjectMapper());
    }

    @AfterEach
    void stopFormServer() { formServer.stop(0); }

    @Test void renderExpandsCustomFormTagIntoFormHtml() {
        TemplateEngine withForm = new TemplateEngine(formService);
        String pageTemplate = "<div class=\"idx-contact\"><h1>Contact</h1>"
            + "<custom-form documentId=\"FORM1\"></custom-form></div>";
        RenderResult result = withForm.render(pageTemplate, Map.of(), Map.of(), "en", "myk");
        String html = result.html();
        assertTrue(html.contains("action=\"/en/internal-api/custom-form\""),
            "<custom-form> 应渲染为表单，action 指向提交端点，实际: " + html);
        assertTrue(html.contains("name=\"website\""), "表单应含蜜罐字段，实际: " + html);
        assertTrue(html.contains("name=\"formDocumentId\" value=\"FORM1\""),
            "表单应含隐藏 formDocumentId，实际: " + html);
        assertFalse(html.contains("<custom-form"), "原始 <custom-form> 标签应被替换移除，实际: " + html);
    }

    @Test void renderDocumentExpandsCustomFormTagInBody() {
        TemplateEngine withForm = new TemplateEngine(formService);
        String layout = "<html><head><title>Contact</title></head><body>"
            + "<custom-form documentId=\"FORM1\"></custom-form><Page/></body></html>";
        RenderResult result = withForm.renderDocument(layout, Map.of(), Map.of(), "en", "myk");
        String html = result.html();
        assertTrue(html.contains("action=\"/en/internal-api/custom-form\""),
            "renderDocument 也应替换 <custom-form>，实际: " + html);
        assertFalse(html.contains("<custom-form"), "原始标签应被替换移除，实际: " + html);
    }

    @Test void renderWithoutCustomFormTagLeavesHtmlUnchanged() {
        TemplateEngine withForm = new TemplateEngine(formService);
        String pageTemplate = "<div><h1>No form</h1><p>plain</p></div>";
        RenderResult result = withForm.render(pageTemplate, Map.of(), Map.of(), "en", "myk");
        String html = result.html();
        assertTrue(html.contains("No form"), "无 <custom-form> 标签 → 输出不变，实际: " + html);
        assertFalse(html.contains("cc-custom-form"), "不应出现表单标记，实际: " + html);
    }

    @Test void renderWithoutFormServiceLeavesTagUnchanged() {
        // 无 FormService（null）→ 委托现有 3-arg 语义，<custom-form> 标签不被替换（保持原输出）。
        String pageTemplate = "<div><custom-form documentId=\"FORM1\"></custom-form></div>";
        RenderResult result = engine.render(pageTemplate, Map.of(), Map.of(), "en", "myk");
        assertTrue(result.html().contains("<custom-form"), "null FormService → 标签保留，实际: " + result.html());
    }
}
