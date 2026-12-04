package com.mckay.engine;

import com.mckay.engine.controller.PageController;
import io.micronaut.context.ApplicationContext;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DI 装配冒烟测试：boot Micronaut context（不发 HTTP，bean 惰性，startApplication=false 不启 server），
 * 验证整个 bean 图（PageController → PageRenderer → 服务链 + @Factory 注册表/StrapiClient）可装配不炸。
 * 配置来自 src/test/resources/application-test.properties（cms.base-url / cms.token）。
 */
@MicronautTest(startApplication = false)
class EngineContextTest {

    @Inject
    ApplicationContext context;

    @Inject
    PageController controller;

    @Inject
    com.mckay.engine.cache.CacheService cacheService;

    @Inject
    com.mckay.engine.cache.Cache cache;

    @Inject
    com.mckay.engine.service.SiteConfigService siteConfigService;

    @Inject
    com.mckay.engine.service.StaticFileService staticFileService;

    @Inject
    com.mckay.engine.datasource.LegacyDataSourceParser legacyParser;

    @Test
    void legacyParserBeanInjected() {
        assertNotNull(legacyParser);
    }

    @Test
    void contextBootsAndPageControllerInjects() {
        assertNotNull(context);
        assertTrue(context.isRunning());
        assertNotNull(controller);
    }

    @Test
    void cacheBeansInjected() {
        assertNotNull(cacheService);
        assertNotNull(cache);
        assertTrue(cache instanceof com.mckay.engine.cache.InMemoryCache,
            "redis.enabled 未开时默认 InMemoryCache，实际: " + cache.getClass().getSimpleName());
    }

    @Test
    void configAndStaticBeansInjected() {
        assertNotNull(siteConfigService);
        assertNotNull(staticFileService);
    }
}
