package com.mckay.engine.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MailService（邮件通知 路B）：best-effort HTTP POST 到 email.send-url。断言：
 * 成功 → POST 含 site/to/subject/html 且返回 true；email 服务 500 → 返回 false 不抛；
 * send-url 为空 → 不 POST 返回 false。
 */
class MailServiceTest {
    private HttpServer server;
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<Integer> lastStatus = new AtomicReference<>(200);

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/send", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes()));
            int status = lastStatus.get();
            byte[] body = "{}".getBytes();
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() { server.stop(0); }

    private String sendUrl() {
        return "http://localhost:" + server.getAddress().getPort() + "/api/send";
    }

    @Test
    void sendPostsSiteAndBodyAndReturnsTrue() throws Exception {
        MailService mail = new MailService(new ObjectMapper(), sendUrl());
        boolean ok = mail.send("New lead", "<p>Alice</p>", "sales@myk.com", "demo-site");
        assertTrue(ok, "2xx 应返回 true");
        JsonNode root = new ObjectMapper().readTree(lastBody.get());
        assertEquals("demo-site", root.get("site").asText());
        assertEquals("sales@myk.com", root.get("to").asText());
        assertEquals("New lead", root.get("subject").asText());
        assertEquals("<p>Alice</p>", root.get("html").asText());
    }

    @Test
    void sendPassesBlankRecipientThroughForSiteConfigResolution() throws Exception {
        MailService mail = new MailService(new ObjectMapper(), sendUrl());
        mail.send("New lead", "<p>x</p>", null, "demo-site");
        JsonNode root = new ObjectMapper().readTree(lastBody.get());
        assertEquals("", root.get("to").asText(), "收件人空 → 交给 email 服务按 site-config 解析");
        assertEquals("demo-site", root.get("site").asText());
    }

    @Test
    void emailService500ReturnsFalseNoThrow() {
        lastStatus.set(500);
        MailService mail = new MailService(new ObjectMapper(), sendUrl());
        boolean ok = mail.send("New lead", "<p>x</p>", "sales@myk.com", "demo-site");
        assertFalse(ok, "email 服务 5xx → 返回 false（best-effort 不抛）");
    }

    @Test
    void blankSendUrlSkipsPostReturnsFalse() throws Exception {
        String before = lastBody.get();
        MailService mail = new MailService(new ObjectMapper(), "");
        boolean ok = mail.send("New lead", "<p>x</p>", "sales@myk.com", "demo-site");
        assertFalse(ok, "send-url 为空 → 不发送返回 false");
        assertEquals(before, lastBody.get(), "send-url 为空不应触发 POST");
    }
}
