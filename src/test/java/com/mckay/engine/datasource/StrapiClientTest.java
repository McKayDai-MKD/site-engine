package com.mckay.engine.datasource;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class StrapiClientTest {
    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastAuthHeader = new AtomicReference<>();
    private final AtomicReference<String> lastPostBody = new AtomicReference<>();
    private final AtomicReference<String> lastContentType = new AtomicReference<>();

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/products", exchange -> {
            lastAuthHeader.set(exchange.getRequestHeaders().getFirst("x-api-token"));
            byte[] body = "{\"data\":[{\"Name\":\"A\"},{\"Name\":\"B\"}]}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/custom-form-submissions", exchange -> {
            lastAuthHeader.set(exchange.getRequestHeaders().getFirst("x-api-token"));
            lastContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            lastPostBody.set(new String(exchange.getRequestBody().readAllBytes()));
            byte[] body = "{\"data\":{\"documentId\":\"SUB1\"}}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/api/post-error", exchange -> {
            exchange.sendResponseHeaders(400, -1);
            exchange.close();
        });
        server.createContext("/api/missing", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        baseUrl = "http://localhost:" + server.getAddress().getPort();
    }

    @AfterEach void stop() { server.stop(0); }

    @Test void fetchesJsonWithAuthToken() throws Exception {
        StrapiClient client = new StrapiClient(baseUrl, "test-token");
        String json = client.get("/api/products?locale=en");
        assertTrue(json.contains("\"Name\":\"A\""));
        assertEquals("test-token", lastAuthHeader.get());
    }

    @Test void throwsOnNonSuccess() {
        StrapiClient client = new StrapiClient(baseUrl, "test-token");
        assertThrows(StrapiQueryException.class, () -> client.get("/api/missing"));
    }

    @Test void defaultClientUsesHttp11() throws Exception {
        // 回归：StrapiClient 必须用 HTTP/1.1。Java HttpClient 默认 HTTP/2（ALPN），
        // 会对某些真实服务器（如本机 node Strapi/Koa）协商挂起 → 10s 超时 → 500。
        // 若有人改回 HttpClient.newHttpClient()（version=HTTP_2），此测试必失败。
        StrapiClient client = new StrapiClient("http://localhost:1", "test");
        Field field = StrapiClient.class.getDeclaredField("httpClient");
        field.setAccessible(true);
        HttpClient hc = (HttpClient) field.get(client);
        assertEquals(HttpClient.Version.HTTP_1_1, hc.version());
    }

    @Test void newHttp11ClientHelperIsHttp11() {
        // 直接验证 package-private helper 构造的 client 版本。
        assertEquals(HttpClient.Version.HTTP_1_1, StrapiClient.newHttp11Client().version());
    }

    @Test void usesBearerAuthorizationWhenConfigured() throws Exception {
        // legacy Strapi 用 Authorization: Bearer 认证（非 x-api-token）。Bearer 模式下应发 Authorization 头。
        server.createContext("/api/bearer-check", exchange -> {
            lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] b = "{\"data\":[]}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, b.length);
            exchange.getResponseBody().write(b);
            exchange.close();
        });
        StrapiClient client = new StrapiClient(baseUrl, "test-token", "bearer");
        client.get("/api/bearer-check");
        assertEquals("Bearer test-token", lastAuthHeader.get(),
            "Bearer 模式应发 Authorization: Bearer <token>");
    }

    @Test void defaultsToXApiTokenHeader() {
        // 默认认证模式是 x-api-token（Example headless-cms 规范），兼容 site-strapi。
        StrapiClient client = new StrapiClient(baseUrl, "test-token");
        client.get("/api/products?locale=en");
        assertEquals("test-token", lastAuthHeader.get(),
            "默认应发 x-api-token 头");
    }

    @Test void postSendsJsonWithAuthAndContentType() {
        // POST 提交询盘线索：应发 x-api-token 认证头 + Content-Type: application/json + JSON body。
        StrapiClient client = new StrapiClient(baseUrl, "test-token");
        String json = client.post("/api/custom-form-submissions", "{\"data\":{}}");
        assertNotNull(json, "post 应返回响应体");
        assertTrue(json.contains("SUB1"), "应返回创建后的文档，实际: " + json);
        assertEquals("test-token", lastAuthHeader.get(), "POST 应带 x-api-token");
        assertEquals("application/json", lastContentType.get(), "POST 应带 Content-Type: application/json");
        assertEquals("{\"data\":{}}", lastPostBody.get(), "POST body 应原样透传，实际: " + lastPostBody.get());
    }

    @Test void postThrowsOnNonSuccess() {
        // POST 失败（Strapi 4xx）→ 抛 StrapiQueryException。
        StrapiClient client = new StrapiClient(baseUrl, "test-token");
        assertThrows(StrapiQueryException.class,
            () -> client.post("/api/post-error", "{}"));
    }

    @Test void postUsesBearerAuthWhenConfigured() throws Exception {
        // Bearer 模式 POST 应带 Authorization: Bearer。
        server.createContext("/api/post-bearer", exchange -> {
            lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastPostBody.set(new String(exchange.getRequestBody().readAllBytes()));
            byte[] b = "{\"data\":{\"documentId\":\"X\"}}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, b.length);
            exchange.getResponseBody().write(b);
            exchange.close();
        });
        StrapiClient client = new StrapiClient(baseUrl, "test-token", "bearer");
        client.post("/api/post-bearer", "{\"data\":{}}");
        assertEquals("Bearer test-token", lastAuthHeader.get(),
            "Bearer 模式 POST 应发 Authorization: Bearer <token>");
        assertEquals("{\"data\":{}}", lastPostBody.get());
    }
}
