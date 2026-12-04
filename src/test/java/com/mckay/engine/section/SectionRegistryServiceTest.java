package com.mckay.engine.section;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SectionRegistryService：collectionName→Section 从 Strapi section-registries 集合读取，
 * 低层 StrapiClient（不经 SectionRegistry gate），合并到默认映射，缓存 + 降级兜底。
 */
class SectionRegistryServiceTest {
    private HttpServer server;
    private CacheService cache;
    private SectionRegistryService svc;
    /** 可变 handler 状态：body（JSON）与 statusCode，测试改后直接触达下一次请求。 */
    private final java.util.concurrent.atomic.AtomicReference<String> body = new java.util.concurrent.atomic.AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicInteger status = new java.util.concurrent.atomic.AtomicInteger(200);

    @BeforeEach
    void start() throws IOException {
        cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/section-registries", exchange -> {
            int code = status.get();
            String payload = body.get();
            byte[] raw = (payload == null ? "{\"data\":[]}" : payload).getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, raw.length);
            exchange.getResponseBody().write(raw);
            exchange.close();
        });
        server.start();
        svc = new SectionRegistryService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            cache, new ObjectMapper());
    }

    @AfterEach
    void stop() { server.stop(0); }

    /** 设置 /api/section-registries 返回的 JSON（HTTP 200）。 */
    private void stubSectionRegistries(String json) {
        body.set(json);
        status.set(200);
    }

    @Test
    void mergesConfigOverDefaultsRetainingUnlistedCollections() {
        // Strapi 覆盖 page→BUSINESS + 新增 team→FEEDBACK；未列出的默认（product/site-config 等）保留。
        stubSectionRegistries("{\"data\":["
            + "{\"collectionName\":\"page\",\"section\":\"BUSINESS\"},"
            + "{\"collectionName\":\"team\",\"section\":\"FEEDBACK\"}],\"meta\":{}}");
        Map<String, Section> m = svc.current();
        assertEquals(Section.BUSINESS, m.get("page"), "Strapi 覆盖 page");
        assertEquals(Section.FEEDBACK, m.get("team"), "Strapi 新增 team");
        assertEquals(Section.BUSINESS, m.get("product"), "默认 product 保留");
        assertEquals(Section.SYSTEM, m.get("site-config"), "默认 site-config 保留");
        assertEquals(Section.TEMPLATE, m.get("ui-component"), "默认 ui-component 保留");
    }

    @Test
    void fallsBackToDefaultsOnHttpError() {
        // HTTP 500 → 只用默认，不抛异常（boot 永不炸）。
        status.set(500);
        Map<String, Section> m = svc.current();
        assertEquals(Section.TEMPLATE, m.get("page"), "page 默认 TEMPLATE");
        assertEquals(Section.BUSINESS, m.get("product"), "product 默认 BUSINESS");
        assertDoesNotThrow(svc::current);
    }

    @Test
    void fallsBackToDefaultsOnEmptyData() {
        // 空 data → 只用默认。
        stubSectionRegistries("{\"data\":[],\"meta\":{}}");
        Map<String, Section> m = svc.current();
        assertEquals(Section.TEMPLATE, m.get("page"));
        assertEquals(Section.SYSTEM, m.get("site-config"));
    }

    @Test
    void gdoTypesDefaultToBusiness() {
        // GDO 决策证据类型（business§）默认 BUSINESS，即使 Strapi section-registry 空。
        stubSectionRegistries("{\"data\":[],\"meta\":{}}");
        Map<String, Section> m = svc.current();
        assertEquals(Section.BUSINESS, m.get("case"), "case 默认 BUSINESS");
        assertEquals(Section.BUSINESS, m.get("testimonial"), "testimonial 默认 BUSINESS");
        assertEquals(Section.BUSINESS, m.get("boundary"), "boundary 默认 BUSINESS");
        assertEquals(Section.BUSINESS, m.get("faq"), "faq 默认 BUSINESS");
    }

    @Test
    void dynamicRefreshPicksUpChangedPayloadAfterCacheInvalidation() throws IOException {
        // 首次读 page→BUSINESS；deleteByPrefix 清 section-registry 缓存后重读 page→SYSTEM。
        stubSectionRegistries("{\"data\":[{\"collectionName\":\"page\",\"section\":\"BUSINESS\"}],\"meta\":{}}");
        assertEquals(Section.BUSINESS, svc.current().get("page"));

        // 换 payload + 清缓存 → 重读
        stubSectionRegistries("{\"data\":[{\"collectionName\":\"page\",\"section\":\"SYSTEM\"}],\"meta\":{}}");
        cache.deleteByPrefix("section-registry");
        assertEquals(Section.SYSTEM, svc.current().get("page"), "清 section-registry 缓存后应读到新配置");
    }

    @Test
    void unknownEnumRowIsSkippedWithDefaultsRetained() {
        // section 非法枚举（BOGUS）→ 该行跳过，page 保持默认，不抛异常。
        stubSectionRegistries("{\"data\":["
            + "{\"collectionName\":\"page\",\"section\":\"BOGUS\"},"
            + "{\"collectionName\":\"product\",\"section\":\"BUSINESS\"}],\"meta\":{}}");
        Map<String, Section> m = svc.current();
        assertEquals(Section.TEMPLATE, m.get("page"), "非法枚举行应跳过 → page 默认 TEMPLATE");
        assertEquals(Section.BUSINESS, m.get("product"));
    }
}