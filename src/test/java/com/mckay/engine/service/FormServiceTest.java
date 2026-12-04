package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.CustomForm;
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
 * FormService：按 documentId 读自定义表单（custom-form 集合，BUSINESS 段），渲染完整表单 HTML。
 * 断言：action、隐藏 formDocumentId + 蜜罐 website、必填/type=email 属性、data-error-* i18n 属性。
 */
class FormServiceTest {
    private HttpServer server;
    private CacheService cache;
    private FormService formService;
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastQuery = new AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicInteger fetchCount = new java.util.concurrent.atomic.AtomicInteger();

    @BeforeEach
    void start() throws IOException {
        cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/custom-forms/", exchange -> {
            fetchCount.incrementAndGet();
            lastPath.set(exchange.getRequestURI().getPath());
            lastQuery.set(exchange.getRequestURI().getQuery());
            boolean known = exchange.getRequestURI().getPath().endsWith("/FORM1");
            byte[] body = (known ? "{\"data\":{"
                + "\"documentId\":\"FORM1\",\"slug\":\"contact\","
                + "\"dataFormId\":\"custom-form-submission\","
                + "\"submitButtonText\":\"Send\","
                + "\"submittedSuccessMessage\":\"Thank you!\","
                + "\"fields\":["
                + "{\"name\":\"name\",\"label\":\"Name\",\"type\":\"Text\",\"required\":true,"
                + "\"ifEmptyErrorMessage\":\"Please enter your name\",\"dataFormFieldId\":\"name\","
                + "\"placeholderText\":\"Your name\"},"
                + "{\"name\":\"email\",\"label\":\"Email\",\"type\":\"Email\",\"required\":true,"
                + "\"ifEmptyErrorMessage\":\"Please enter your email\","
                + "\"ifFormatErrorMessage\":\"Please enter a valid email\","
                + "\"dataFormFieldId\":\"email\",\"placeholderText\":\"you@example.com\"},"
                + "{\"name\":\"message\",\"label\":\"Message\",\"type\":\"TextArea\","
                + "\"dataFormFieldId\":\"message\",\"placeholderText\":\"Your message\"}"
                + "]}}" : "{\"data\":null}").getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        SectionRegistry business = new SectionRegistry(Map.of("custom-form", Section.BUSINESS));
        formService = new FormService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            business, cache, new ObjectMapper());
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void getFormByDocumentIdParsesForm() {
        CustomForm form = formService.getForm("FORM1");
        assertNotNull(form);
        assertEquals("FORM1", form.documentId());
        assertEquals("contact", form.slug());
        assertEquals("custom-form-submission", form.dataFormId());
        assertEquals(3, form.fields().size());
        assertEquals("name", form.fields().get(0).name());
        assertTrue(form.fields().get(0).required());
    }

    @Test
    void fetchQueriesDeepPopulateForFields() {
        // repeatable 组件字段（fields）默认不返回，必须 populate[fields][populate]=*（真实 Strapi 实测）。
        formService.getForm("FORM1");
        String q = lastQuery.get();
        assertNotNull(q, "FormService 应带 populate 查询字段");
        assertTrue(q.contains("populate[fields][populate]=*"),
            "应深层 populate fields（否则字段为空），实际 query: " + q);
    }

    @Test
    void getFormUnknownDocumentReturnsNull() {
        lastPath.set(""); // 复位
        assertNull(formService.getForm("NOPE"), "未知 documentId → null 而非抛异常");
    }

    @Test
    void formCacheKeyIsSiteIsolated() {
        // 多租户：同一 documentId 不同 site 不得串缓存（key 应含 site）。
        // 行为观测：同 site 二次调用命中缓存（fetch 不增）；换 site 必须重新 fetch（不命中对方缓存）。
        fetchCount.set(0);
        assertNotNull(formService.getForm("FORM1", "hose"));
        int afterFirst = fetchCount.get();
        assertFalse(afterFirst == 0, "首拉应触发 fetch");
        assertNotNull(formService.getForm("FORM1", "hose"));
        assertEquals(afterFirst, fetchCount.get(), "同 site 二次调用应命中缓存（不得重复 fetch）");
        assertNotNull(formService.getForm("FORM1", "adapter"));
        assertEquals(afterFirst + 1, fetchCount.get(),
            "不同 site 同 documentId 应重新 fetch（缓存 key 必须含 site，防跨站串缓存）");
        // 单站向后兼容：无 site 调用仍工作（key 归入 shared）
        assertNotNull(formService.getForm("FORM1"));
        assertEquals(afterFirst + 2, fetchCount.get(), "无 site 调用应走独立的 shared 缓存 key");
    }

    @Test
    void renderHtmlHasActionAndHiddenFormDocumentId() {
        CustomForm form = formService.getForm("FORM1");
        String html = formService.renderHtml(form, "en");
        assertTrue(html.contains("action=\"/en/internal-api/custom-form\""), "表单 action 应指向提交端点: " + html);
        assertTrue(html.contains("method=\"post\""), "应为 POST");
        assertTrue(html.contains("class=\"cc-custom-form\""), "应带 cc-custom-form 类");
        assertTrue(html.contains("name=\"formDocumentId\" value=\"FORM1\""),
            "应含隐藏 formDocumentId，实际: " + html);
        assertTrue(html.contains("novalidate"), "应含 novalidate 关闭浏览器原生校验");
    }

    @Test
    void renderHtmlHasHoneypotField() {
        String html = formService.renderHtml(formService.getForm("FORM1"), "en");
        assertTrue(html.contains("name=\"website\""), "应含蜜罐 website 字段，实际: " + html);
    }

    @Test
    void renderHtmlHasRequiredAndEmailTypeAttributes() {
        String html = formService.renderHtml(formService.getForm("FORM1"), "en");
        // name 字段必填
        assertTrue(html.contains("name=\"name\""), "字段 name 应为 dataFormFieldId，实际: " + html);
        assertTrue(html.contains("required"), "必填字段应带 required");
        // email 字段 type=email + maxlength=320
        assertTrue(html.contains("type=\"email\""), "email 字段应 type=email，实际: " + html);
        assertTrue(html.contains("maxlength=\"320\""), "email 字段应 maxlength=320");
    }

    @Test
    void renderHtmlHasDataErrorI18nAttributes() {
        String html = formService.renderHtml(formService.getForm("FORM1"), "en");
        assertTrue(html.contains("data-error-empty=\"Please enter your name\""),
            "必填字段应带 data-error-empty，实际: " + html);
        assertTrue(html.contains("data-error-format=\"Please enter a valid email\""),
            "email 字段应带 data-error-format，实际: " + html);
    }

    @Test
    void renderHtmlHasSubmitButtonAndSuccessMessage() {
        String html = formService.renderHtml(formService.getForm("FORM1"), "en");
        assertTrue(html.contains(">Send</button>"), "应含提交按钮文本，实际: " + html);
        assertTrue(html.contains("Thank you!"), "应含成功提示文本，实际: " + html);
    }

    @Test
    void renderHtmlRendersSelectOptions() {
        // 单独构造带 Select 字段的表单，验证 options 渲染
        CustomForm form = new CustomForm("F2", "sel", "df", "Submit", "Ok", "myk",
            java.util.List.of(new com.mckay.engine.model.FormField("c", "Country", "Select", false,
                null, null, "Pick", "c", "[\"US\",\"CN\"]", null)), null, null);
        String html = formService.renderHtml(form, "en");
        assertTrue(html.contains("<select"), "Select 字段应渲染 <select>，实际: " + html);
        assertTrue(html.contains("value=\"US\""), "应含 US option，实际: " + html);
        assertTrue(html.contains("value=\"CN\""), "应含 CN option，实际: " + html);
    }

    @Test
    void loadGatedWhenNotBusinessSection() {
        // custom-form 分区非 BUSINESS → load 抛 IllegalArgumentException（配置错误 fail-closed）
        SectionRegistry nonBusiness = new SectionRegistry(Map.of("custom-form", Section.TEMPLATE));
        FormService svc = new FormService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            nonBusiness, cache, new ObjectMapper());
        assertThrows(IllegalArgumentException.class, () -> svc.getForm("FORM1"),
            "custom-form 必须 BUSINESS 段，否则抛配置错误");
    }

    @Test
    void renderHtmlIncludesCaptchaWhenEnabled() {
        CaptchaService captcha = new CaptchaService(cache, 300);
        FormService withCaptcha = new FormService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            new SectionRegistry(Map.of("custom-form", Section.BUSINESS)),
            cache, new ObjectMapper(), captcha);
        String html = withCaptcha.renderHtml(formService.getForm("FORM1"), "en");
        assertTrue(html.contains("cc-form-captcha"), "启用验证码时应渲染验证码块");
        assertTrue(html.contains("captchaToken"), "应含 captchaToken 隐藏字段");
        assertTrue(html.contains("/internal-api/captcha"), "应含验证码端点引用");
    }

    @Test
    void renderHtmlRendersFileFieldAndEnctype() {
        CustomForm form = new CustomForm("F3", "up", "df", "Submit", "Ok", "myk",
            java.util.List.of(new com.mckay.engine.model.FormField("file", "Attach", "UploadFile", false,
                null, null, null, "file", null, null)), null, null);
        String html = formService.renderHtml(form, "en");
        assertTrue(html.contains("enctype=\"multipart/form-data\""), "含文件字段应加 enctype，实际: " + html);
        assertTrue(html.contains("type=\"file\""), "应渲染 file input，实际: " + html);
    }

    @Test
    void renderHtmlNoEnctypeWithoutFileField() {
        String html = formService.renderHtml(formService.getForm("FORM1"), "en");
        assertFalse(html.contains("enctype=\"multipart/form-data\""), "无文件字段不应加 enctype");
    }
}