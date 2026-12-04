package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TranslationService（i18n §10 pass-1）：从 site-config 的 translations JSON 字段解析翻译表。
 * 断言：translationsFor(locale) 返回该 locale 的 map；无 translations → 空 map；缺 SiteConfigService → 空 map。
 */
class TranslationServiceTest {
    private HttpServer server;
    private SiteConfigService siteConfigService;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        // 带 translations 的 site-config（flat + 嵌套 locale 两种形态：en 为 flat 顶层，zh 为嵌套子 map）
        server.createContext("/api/site-configs", exchange -> {
            byte[] body = ("{\"data\":[{\"site\":\"myk-site\",\"defaultLocale\":\"en\","
                + "\"translations\":{"
                + "\"en\":{\"greeting\":\"Hello\",\"title\":\"Contact Us\"},"
                + "\"zh\":{\"greeting\":\"你好\",\"title\":\"联系我们\"}"
                + "}}]}").getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://localhost:" + server.getAddress().getPort();
        SectionRegistry sections = new SectionRegistry(Map.of("site-config", Section.SYSTEM));
        StrapiClient client = new StrapiClient(base, "test-token");
        CacheService cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        siteConfigService = new SiteConfigService(client, sections, cache, new ObjectMapper());
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void resolvesTranslationsForLocale() {
        TranslationService ts = new TranslationService(siteConfigService);
        Map<String, Object> en = ts.translationsFor("en", "myk-site");
        assertEquals("Hello", en.get("greeting"), "locale=en 应返回 en 子 map");
        assertEquals("Contact Us", en.get("title"));
        Map<String, Object> zh = ts.translationsFor("zh", "myk-site");
        assertEquals("你好", zh.get("greeting"), "locale=zh 应返回 zh 子 map");
    }

    @Test
    void returnsEmptyMapWhenNoSiteConfigService() {
        TranslationService ts = new TranslationService(null);
        assertTrue(ts.translationsFor("en", "myk-site").isEmpty(), "无 SiteConfigService → 空 map");
    }

    // ===== translate(locale, key) 增强：Java 侧查找，fail-soft =====

    @Test
    void translateReturnsLocaleString() {
        TranslationService ts = new TranslationService(siteConfigService);
        assertEquals("Hello", ts.translate("en", "myk-site", "greeting"), "locale=en 应取 en 表");
        assertEquals("你好", ts.translate("zh", "myk-site", "greeting"), "locale=zh 应取 zh 表");
        assertEquals("联系我们", ts.translate("zh", "myk-site", "title"));
    }

    @Test
    void translateFailsSoftToKeyWhenMissing() {
        TranslationService ts = new TranslationService(siteConfigService);
        assertEquals("nope", ts.translate("en", "myk-site", "nope"), "缺 key → 返回 key 本身");
        assertEquals("greeting", ts.translate("fr", "myk-site", "greeting"), "无该 locale 表 → 返回 key");
    }

    @Test
    void translateConvenienceOverloadWithoutSite() {
        TranslationService ts = new TranslationService(siteConfigService);
        assertEquals("Hello", ts.translate("en", "greeting"), "便捷重载 site 缺省 → 仍取 en 表");
    }
}