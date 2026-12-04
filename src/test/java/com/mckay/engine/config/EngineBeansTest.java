package com.mckay.engine.config;

import com.mckay.engine.cache.LettuceRedisBackend;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

/**
 * EngineBeans @PreDestroy 接线验证：redis.enabled=true 时创建的 Lettuce 后端，
 * 在 @Factory 关闭（context 优雅关机）时 close() 被调用，防连接池/线程池泄漏。
 * 另含多租户 SiteResolver bean 装配验证（Task 2，P4）。
 */
@MicronautTest(startApplication = false)
class EngineBeansTest {

    /** 多租户站点解析 bean 装配验证：SiteResolver 必须被 @Factory 组合为可注入 bean。 */
    @Test
    void siteResolverBeanIsPresent(com.mckay.engine.service.SiteResolver resolver) {
        org.junit.jupiter.api.Assertions.assertNotNull(resolver);
    }

    /** 记录 close 被调用的 Lettuce 后端探针（连真实 redis 6379 构造，验证 @PreDestroy 接线而非内联逻辑）。 */
    private static final class ClosingProbe extends LettuceRedisBackend {
        boolean closed = false;
        ClosingProbe() { super("redis://localhost:6379"); }
        @Override public void close() { this.closed = true; }
    }

    private static void setRedisBackend(EngineBeans beans, LettuceRedisBackend backend) throws Exception {
        Field f = EngineBeans.class.getDeclaredField("redisBackend");
        f.setAccessible(true);
        f.set(beans, backend);
    }

    private static LettuceRedisBackend getRedisBackend(EngineBeans beans) throws Exception {
        Field f = EngineBeans.class.getDeclaredField("redisBackend");
        f.setAccessible(true);
        return (LettuceRedisBackend) f.get(beans);
    }

    private static boolean redisReachable() {
        try (java.net.Socket s = new java.net.Socket("localhost", 6379)) {
            return s.isConnected();
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    void closeShutsDownConfiguredRedisBackend() throws Exception {
        // 依赖真实 redis 6379（本机有 redis 容器）。无 redis 时跳过（CI/无 redis 环境不炸）。
        Assumptions.assumeTrue(redisReachable(), "requires local redis on 6379");
        EngineBeans beans = new EngineBeans();
        ClosingProbe probe = new ClosingProbe();
        setRedisBackend(beans, probe);
        beans.close();
        assertTrue(probe.closed, "redis 后端必须在 @PreDestroy close() 时被关闭");
        assertNull(getRedisBackend(beans), "close 后应清空 backend 引用（防重复关闭）");
    }

    @Test
    void closeIsNoOpWhenNoRedisBackend() {
        // redis.enabled=false（默认 InMemoryCache）时无 backend → close() 不应抛异常。
        EngineBeans beans = new EngineBeans();
        assertDoesNotThrow(beans::close);
    }

    @Test
    void redisEnabledRequiresSite() {
        // redis.enabled=true 且 cms.site 为空 → 抛异常，防共享 Redis 多实例 key 交叉污染。
        EngineBeans beans = new EngineBeans();
        assertThrows(IllegalArgumentException.class,
            () -> beans.cache(true, "redis://localhost:6379", "", ""),
            "redis 启用时必须配置 cms.site 或 cms.platform-domain（共享 Redis 需站点作用域防 key 交叉污染）");
    }

    @Test
    void redisEnabledWithSiteIsAllowed() {
        Assumptions.assumeTrue(redisReachable(), "requires local redis on 6379");
        EngineBeans beans = new EngineBeans();
        // cms.site 非空 → 允许创建（连真实 redis 6379）。
        assertDoesNotThrow(() -> beans.cache(true, "redis://localhost:6379", "demo-site", ""));
        beans.close(); // 清理 redis 连接
    }

    @Test
    void redisEnabledWithPlatformDomainIsAllowedEvenWhenSiteEmpty() {
        // 多租户：site 按 Host 解析、缓存 key 已含 :site=，故 cms.site 为空 + cms.platform-domain 非空 → 允许创建
        // （Task 8：Redis 守卫放宽，不再强制 cms.site）。
        Assumptions.assumeTrue(redisReachable(), "requires local redis on 6379");
        EngineBeans beans = new EngineBeans();
        assertDoesNotThrow(() -> beans.cache(true, "redis://localhost:6379", "", "mk-service.cn"));
        beans.close(); // 清理 redis 连接
    }

    @Test
    void redisDisabledAllowsEmptySite() {
        // redis.enabled=false（InMemoryCache，无共享风险）→ 即便 cms.site 为空也允许。
        EngineBeans beans = new EngineBeans();
        assertDoesNotThrow(() -> beans.cache(false, "redis://localhost:6379", "", ""));
    }

    @Test
    void collectionRegistryMarksConfiguredSiteScopedCollections() {
        // 共享模式 site-scoping 接线：cms.site-scoped-collections 指定的集合 isSiteScoped=true。
        EngineBeans beans = new EngineBeans();
        com.mckay.engine.datasource.CollectionRegistry reg = beans.collectionRegistry("news-center,product");
        assertTrue(reg.isSiteScoped("news-center"), "配置的 news-center 应 site-scoped");
        assertTrue(reg.isSiteScoped("product"), "配置的 product 应 site-scoped");
        assertFalse(reg.isSiteScoped("page"), "未配置的 page 不应 site-scoped");
        assertFalse(reg.isSiteScoped("ui-component"), "未配置的 ui-component 不应 site-scoped");
    }

    @Test
    void collectionRegistryDefaultsToNoSiteScoped() {
        // 默认（交付模式/引擎自有 Strapi）无 site-scoped 集合 → 不注入 site=（共享模式静默失效的修复）。
        EngineBeans beans = new EngineBeans();
        com.mckay.engine.datasource.CollectionRegistry reg = beans.collectionRegistry("");
        assertFalse(reg.isSiteScoped("news-center"), "默认空配置 → 无 site-scoped 集合");
        assertFalse(reg.isSiteScoped("product"));
    }

    @Test
    void collectionRegistryResolvesBusinessGdoPluralPaths() {
        // GDO 决策证据类型（business§）应作为 DataSource 目标：case→cases 等复数路径可解析。
        EngineBeans beans = new EngineBeans();
        com.mckay.engine.datasource.CollectionRegistry reg = beans.collectionRegistry("");
        assertEquals("cases", reg.pluralPath("case"), "case 应解析为 cases");
        assertEquals("testimonials", reg.pluralPath("testimonial"), "testimonial 应解析为 testimonials");
        assertEquals("boundaries", reg.pluralPath("boundary"), "boundary 应解析为 boundaries");
        assertEquals("faqs", reg.pluralPath("faq"), "faq 应解析为 faqs");
    }

    @Test
    void sectionRegistryDelegateFallsBackToDefaults() throws Exception {
        // F4: sectionRegistry() 委托 SectionRegistryService，Strapi 不可达(连不上的端口)时降级默认映射。
        EngineBeans beans = new EngineBeans();
        com.sun.net.httpserver.HttpServer server =
            com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress(0), 0);
        server.createContext("/api/section-registries", exchange -> {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.start();
        try {
            com.mckay.engine.cache.CacheService cache =
                new com.mckay.engine.cache.CacheService(new com.mckay.engine.cache.InMemoryCache(),
                    new com.fasterxml.jackson.databind.ObjectMapper(), 300);
            com.mckay.engine.datasource.StrapiClient client =
                new com.mckay.engine.datasource.StrapiClient(
                    "http://localhost:" + server.getAddress().getPort(), "test-token");
            com.mckay.engine.section.SectionRegistryService svc =
                new com.mckay.engine.section.SectionRegistryService(client, cache,
                    new com.fasterxml.jackson.databind.ObjectMapper());
            com.mckay.engine.section.SectionRegistry registry = beans.sectionRegistry(svc);
            assertEquals(com.mckay.engine.section.Section.TEMPLATE, registry.sectionOf("page"),
                "Strapi 不可达时 sectionRegistry() 委托应降级默认映射 → page=TEMPLATE");
            assertEquals(com.mckay.engine.section.Section.BUSINESS, registry.sectionOf("product"));
        } finally {
            server.stop(0);
        }
    }
}