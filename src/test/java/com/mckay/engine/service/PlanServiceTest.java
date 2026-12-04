package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.SiteConfiguration;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PlanServiceTest {
    private HttpServer server;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/plan-entitlements", exchange -> {
            String body = "{\"data\":[{\"plans\":{"
                + "\"premium\":{\"modules\":[\"ai-content\",\"multi-language\"],\"quotas\":{\"pages\":50,\"locales\":5}},"
                + "\"standard\":{\"modules\":[\"ai-content\"],\"quotas\":{\"pages\":20,\"locales\":2}}},"
                + "\"degraded_notice\":\"当前为{plan}套餐\""
                + "}]}";
            byte[] raw = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, raw.length);
            exchange.getResponseBody().write(raw);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() { server.stop(0); }

    /** 用给定 plan/expiresAt 构造一个 SiteConfigService fake，并装配 PlanService。 */
    private PlanService svcWith(String plan, String expiresAt) {
        SiteConfigService fakeCfg = new SiteConfigService(null, null, null, null) {
            @Override
            public SiteConfiguration getSiteConfig(String site) {
                return new SiteConfiguration(site, "en", List.of("en"), "Example", "", "",
                    Map.of(), plan, expiresAt, "local", null, null);
            }
        };
        return new PlanService(fakeCfg,
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            new CacheService(new InMemoryCache(), mapper, 300), mapper);
    }

    @Test
    void expiredSiteDegradesToNoModules() {
        PlanService svc = svcWith("premium", "2020-01-01T00:00:00Z");
        PlanService.Entitlement e = svc.entitlement("premium-site");
        assertTrue(e.expired(), "过期站点 expired 应为 true");
        assertNotNull(e.modules());
        assertTrue(e.modules().isEmpty(), "过期站点 modules 应为空");
    }

    @Test
    void activeSiteKeepsModules() {
        PlanService svc = svcWith("premium", "2099-01-01T00:00:00Z");
        PlanService.Entitlement e = svc.entitlement("premium-site");
        assertFalse(e.expired(), "未过期站点 expired 应为 false");
        assertTrue(e.hasModule("multi-language"), "premium 站点应含 multi-language 模块");
    }

    @Test void localesQuotaReadsFromQuotas() {
        PlanService svc = svcWith("premium", "2099-01-01T00:00:00Z");
        assertEquals(5, svc.entitlement("premium-site").localesQuota(), "premium 应读 locales=5");
    }

    @Test void localesQuotaDegradesToOneWhenExpired() {
        PlanService expired = svcWith("premium", "2020-01-01T00:00:00Z");
        assertEquals(1, expired.entitlement("premium-site").localesQuota(), "过期应降级为 1");
    }

    @Test void localesQuotaUnlimitedAndDefault() {
        PlanService.Entitlement unlimited = new PlanService.Entitlement(
            "flagship", false, List.of(), Map.of("locales", -1), "");
        assertEquals(Integer.MAX_VALUE, unlimited.localesQuota(), "-1 应转 Integer.MAX_VALUE");
        PlanService.Entitlement missing = new PlanService.Entitlement(
            "standard", false, List.of(), Map.of(), "");
        assertEquals(1, missing.localesQuota(), "缺失应回退 1");
    }
}
