package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.FormField;
import com.mckay.engine.model.CustomForm;
import com.mckay.engine.render.LiquidProcessor;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * FormSubmissionService：校验链（蜜罐 → 限流 → 必填 → 格式）→ 提交 custom-form-submission。
 * 断言：蜜罐→静默成功不 POST；空必填→400+ifEmptyErrorMessage；坏 email→400+ifFormatErrorMessage；
 * 超限→429；合法→StrapiClient.post 带正确 payload（dataFormFieldId 映射）。
 */
class FormSubmissionServiceTest {
    private HttpServer server;
    private CacheService cache;
    private FormSubmissionService service;
    private final AtomicInteger postCount = new AtomicInteger();
    private final AtomicReference<String> lastPostPath = new AtomicReference<>();
    private final AtomicReference<String> lastPostBody = new AtomicReference<>();
    private final AtomicInteger emailCount = new AtomicInteger();
    private final AtomicReference<String> lastEmailBody = new AtomicReference<>();
    private final AtomicReference<Integer> emailStatus = new AtomicReference<>(200);

    @BeforeEach
    void start() throws IOException {
        cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        postCount.set(0);
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/custom-forms/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body;
            if (path.endsWith("/FORM1")) {
                body = "{\"data\":{"
                    + "\"documentId\":\"FORM1\",\"slug\":\"contact\",\"dataFormId\":\"custom-form-submission\","
                    + "\"submitButtonText\":\"Send\",\"submittedSuccessMessage\":\"Thank you!\","
                    + "\"fields\":["
                    + "{\"name\":\"name\",\"label\":\"Name\",\"type\":\"Text\",\"required\":true,"
                    + "\"ifEmptyErrorMessage\":\"Please enter your name\",\"dataFormFieldId\":\"name\"},"
                    + "{\"name\":\"email\",\"label\":\"Email\",\"type\":\"Email\",\"required\":true,"
                    + "\"ifEmptyErrorMessage\":\"Please enter your email\","
                    + "\"ifFormatErrorMessage\":\"Please enter a valid email\","
                    + "\"dataFormFieldId\":\"email\"}"
                    + "]}}";
            } else if (path.endsWith("/FORM2")) {
                // 带 mailTemplate（Liquid 邮件模板）+ mailTo 的表单 —— 路B 邮件通知走此路径。
                body = "{\"data\":{"
                    + "\"documentId\":\"FORM2\",\"slug\":\"quote\",\"dataFormId\":\"custom-form-submission\","
                    + "\"submitButtonText\":\"Send\",\"submittedSuccessMessage\":\"Ok\","
                    + "\"mailTo\":\"sales@myk.com\","
                    + "\"mailTemplate\":\"<p>New lead: {{ name }} / {{ email }} on {{ site }}</p>\","
                    + "\"fields\":["
                    + "{\"name\":\"name\",\"label\":\"Name\",\"type\":\"Text\",\"required\":true,"
                    + "\"ifEmptyErrorMessage\":\"req\",\"dataFormFieldId\":\"name\"},"
                    + "{\"name\":\"email\",\"label\":\"Email\",\"type\":\"Email\",\"required\":true,"
                    + "\"ifEmptyErrorMessage\":\"req\",\"ifFormatErrorMessage\":\"fmt\","
                    + "\"dataFormFieldId\":\"email\"}"
                    + "]}}";
            } else {
                body = "{\"data\":null}";
            }
            byte[] bytes = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/api/custom-form-submissions", exchange -> {
            postCount.incrementAndGet();
            lastPostPath.set(exchange.getRequestURI().toString());
            lastPostBody.set(new String(exchange.getRequestBody().readAllBytes()));
            byte[] body = "{\"data\":{\"documentId\":\"SUB1\"}}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        // 邮件路B：模仿 mk-site-email 微服务的 /api/send 端点（记录 body，可配置 HTML 状态码）。
        server.createContext("/api/send", exchange -> {
            emailCount.incrementAndGet();
            lastEmailBody.set(new String(exchange.getRequestBody().readAllBytes()));
            int status = emailStatus.get();
            byte[] body = "{}".getBytes();
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        SectionRegistry business = new SectionRegistry(Map.of("custom-form", Section.BUSINESS));
        FormService formService = new FormService(new StrapiClient(base, "test-token"), business, cache,
            new ObjectMapper());
        RateLimitService rl = new RateLimitService(cache, 3, 600);
        service = new FormSubmissionService(formService, rl, new StrapiClient(base, "test-token"),
            new ObjectMapper());
    }

    @AfterEach
    void stop() { server.stop(0); }

    private Map<String, String> validPayload() {
        return new java.util.HashMap<>(Map.of(
            "formDocumentId", "FORM1",
            "name", "Alice",
            "email", "alice@example.com"));
    }

    @Test void captchaRejectedWhenMissingOrWrong() {
        CaptchaService captcha = new CaptchaService(cache, 300);
        FormSubmissionService withCaptcha = new FormSubmissionService(
            null, null, null, new ObjectMapper(), null, new LiquidProcessor(), captcha);

        // 无验证码 → CAPTCHA_ERROR（先于蜜罐/表单定位）
        FormSubmissionService.SubmissionResult missing = withCaptcha.submit("en", "myk", "1.2.3.4", validPayload());
        assertEquals(400, missing.status());
        assertEquals("CAPTCHA_ERROR", missing.code());
        assertEquals("captcha", missing.field());

        // 错误验证码 → CAPTCHA_ERROR
        Map<String, String> wrong = validPayload();
        wrong.put("captchaToken", "tok");
        wrong.put("captcha", "WRONG");
        FormSubmissionService.SubmissionResult wr = withCaptcha.submit("en", "myk", "1.2.3.4", wrong);
        assertEquals("CAPTCHA_ERROR", wr.code());
    }

    @Test void honeypotFilledReturnsSilentSuccessNoPost() {
        Map<String, String> p = validPayload();
        p.put("website", "http://spam.example");
        FormSubmissionService.SubmissionResult r = service.submit("en", "myk", "1.2.3.4", p);
        assertEquals(200, r.status());
        assertTrue(r.success(), "蜜罐命中 → 静默成功");
        assertEquals("HONEYPOT", r.code(), "应返回 HONEYPOT 码");
        assertEquals(0, postCount.get(), "蜜罐命中不应持久化 POST");
    }

    @Test void emptyRequiredReturns400WithI18nMessage() {
        Map<String, String> p = validPayload();
        p.put("name", "");
        FormSubmissionService.SubmissionResult r = service.submit("en", "myk", "1.2.3.4", p);
        assertEquals(400, r.status());
        assertFalse(r.success());
        assertEquals("name", r.field(), "应指出缺失字段");
        assertEquals("Please enter your name", r.message(), "应返回字段 ifEmptyErrorMessage");
        assertEquals(0, postCount.get(), "校验失败不应 POST");
    }

    @Test void badEmailReturns400WithFormatMessage() {
        Map<String, String> p = validPayload();
        p.put("email", "not-an-email");
        FormSubmissionService.SubmissionResult r = service.submit("en", "myk", "1.2.3.4", p);
        assertEquals(400, r.status());
        assertFalse(r.success());
        assertEquals("email", r.field());
        assertEquals("Please enter a valid email", r.message(), "应返回字段 ifFormatErrorMessage");
        assertEquals(0, postCount.get());
    }

    @Test void rateLimitedReturns429() {
        // 同一 IP 连续提交超过 max=3 → 429
        for (int i = 0; i < 3; i++) {
            FormSubmissionService.SubmissionResult r = service.submit("en", "myk", "9.9.9.9", validPayload());
            assertEquals(200, r.status(), "前 3 次应成功，第 " + (i + 1) + " 次: " + r);
        }
        FormSubmissionService.SubmissionResult r = service.submit("en", "myk", "9.9.9.9", validPayload());
        assertEquals(429, r.status(), "第 4 次应限流");
        assertFalse(r.success());
        assertEquals("RATE_LIMITED", r.code());
    }

    @Test void validSubmissionPostsWithDataFormFieldIdMapping() throws Exception {
        FormSubmissionService.SubmissionResult r = service.submit("en", "myk", "1.2.3.4", validPayload());
        assertEquals(200, r.status(), "合法提交应成功: " + r);
        assertTrue(r.success());
        assertEquals("Thank you!", r.message(), "应返回 submittedSuccessMessage");
        assertEquals(1, postCount.get(), "应 POST 一次");
        assertTrue(lastPostPath.get().contains("/api/custom-form-submissions"),
            "应 POST 到 custom-form-submissions，实际: " + lastPostPath.get());
        assertTrue(lastPostPath.get().contains("status=published"),
            "应带 status=published 发布，实际: " + lastPostPath.get());
        ObjectMapper mapper = new ObjectMapper();
        com.fasterxml.jackson.databind.JsonNode root = mapper.readTree(lastPostBody.get());
        com.fasterxml.jackson.databind.JsonNode data = root.get("data");
        // 表单字段进 payload（JSON 字段，schema 校验），元数据在顶层。
        com.fasterxml.jackson.databind.JsonNode payloadNode = data.get("payload");
        assertNotNull(payloadNode, "表单字段应进 payload JSON 字段，实际: " + lastPostBody.get());
        assertEquals("Alice", payloadNode.get("name").asText(), "payload 按键 dataFormFieldId=name");
        assertEquals("alice@example.com", payloadNode.get("email").asText(), "payload 按键 dataFormFieldId=email");
        assertNull(data.get("name"), "表单字段不应在顶层（schema 校验会 400）");
        assertEquals("FORM1", data.get("formDocumentId").asText());
        assertEquals("contact", data.get("formSlug").asText());
        assertEquals("custom-form-submission", data.get("dataFormId").asText());
        assertEquals("1.2.3.4", data.get("ip").asText());
        assertEquals("en", data.get("locale").asText());
        assertEquals("myk", data.get("site").asText());
    }

    @Test void unknownFormDocumentReturns400() {
        Map<String, String> p = validPayload();
        p.put("formDocumentId", "NOPE");
        FormSubmissionService.SubmissionResult r = service.submit("en", "myk", "1.2.3.4", p);
        assertEquals(400, r.status());
        assertFalse(r.success());
        assertEquals("FORM_NOT_FOUND", r.code());
        assertEquals(0, postCount.get());
    }

    // ---- 路B 邮件通知：mailTemplate 非空 → 渲染 + POST 到 email send-url（best-effort） ----

    /** 构造带 MailService（指向本测试服务器 /api/send）的完整 FormSubmissionService。 */
    private FormSubmissionService withMail() {
        String base = "http://localhost:" + server.getAddress().getPort();
        SectionRegistry business = new SectionRegistry(Map.of("custom-form", Section.BUSINESS));
        FormService formService = new FormService(new StrapiClient(base, "test-token"), business, cache,
            new ObjectMapper());
        RateLimitService rl = new RateLimitService(cache, 3, 600);
        MailService mail = new MailService(new ObjectMapper(), base + "/api/send");
        return new FormSubmissionService(formService, rl, new StrapiClient(base, "test-token"),
            new ObjectMapper(), mail, new LiquidProcessor());
    }

    private Map<String, String> form2Payload() {
        return new java.util.HashMap<>(Map.of(
            "formDocumentId", "FORM2",
            "name", "Bob",
            "email", "bob@example.com"));
    }

    @Test
    void mailTemplateSetSendsEmailWithRenderedPayload() throws Exception {
        emailCount.set(0);
        FormSubmissionService.SubmissionResult r = withMail().submit("en", "myk", "1.2.3.4", form2Payload());
        assertEquals(200, r.status(), "带 mailTemplate 提交应成功: " + r);
        assertTrue(r.success());
        assertEquals(1, postCount.get(), "应持久化一次（路A）");
        assertEquals(1, emailCount.get(), "mailTemplate 非空应发一次邮件（路B）");
        com.fasterxml.jackson.databind.JsonNode root = new ObjectMapper().readTree(lastEmailBody.get());
        assertEquals("sales@myk.com", root.get("to").asText(), "应使用表单 mailTo 作收件人");
        assertEquals("myk", root.get("site").asText(), "应携带 site 供 email 服务按 site-config 解析 SMTP");
        String html = root.get("html").asText();
        assertTrue(html.contains("New lead: Bob / bob@example.com on myk"),
            "邮件正文应包含渲染后的 payload 值，实际: " + html);
    }

    @Test
    void emailService500StillSubmissionSuccess() {
        emailStatus.set(500);
        FormSubmissionService.SubmissionResult r = withMail().submit("en", "myk", "1.2.3.4", form2Payload());
        assertEquals(200, r.status(), "email 服务 5xx → 提交仍 SUCCESS（best-effort，路B 不打断 路A）");
        assertTrue(r.success());
        assertEquals(1, postCount.get(), "路A CRM 持久化不受路B 失败影响");
    }

    @Test
    void noMailTemplateNoEmailCall() {
        emailCount.set(0);
        // FORM1 无 mailTemplate → 只持久化，不发邮件。
        FormSubmissionService.SubmissionResult r = withMail().submit("en", "myk", "1.2.3.4", validPayload());
        assertEquals(200, r.status());
        assertEquals(1, postCount.get(), "应持久化一次");
        assertEquals(0, emailCount.get(), "无 mailTemplate 不应发邮件");
    }
}