package com.mckay.engine.datasource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class StrapiClientCacheTest {
    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/products", exchange -> {
            requests.incrementAndGet();
            byte[] body = "{\"data\":[{\"Name\":\"A\"}]}".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void repeatedGetHitsCacheNotHttp() {
        CacheService cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        StrapiClient client = new StrapiClient(
            "http://localhost:" + server.getAddress().getPort(), "test-token", cache);
        String q = "/api/products?locale=en";
        String first = client.get(q);
        assertNotNull(first);
        int afterFirst = requests.get();
        assertEquals(1, afterFirst);
        String second = client.get(q);
        assertEquals(first, second);
        assertEquals(afterFirst, requests.get(), "数据层缓存命中后不应再发 HTTP");
    }

    @Test
    void differentPathsDifferentCacheEntries() {
        CacheService cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        StrapiClient client = new StrapiClient(
            "http://localhost:" + server.getAddress().getPort(), "test-token", cache);
        client.get("/api/products?locale=en");
        client.get("/api/products?locale=zh-Hans");
        assertEquals(2, requests.get(), "不同路径应各自取数");
    }
}
