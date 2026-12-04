package com.mckay.engine.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.SiteConfiguration;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SeoService：组织 JSON-LD 结构化数据 + llms.txt 站点摘要 + sitemap urlset XML 生成。
 * 输入来自 site-config（SYSTEM§）与已发布页面 slug 列表（TEMPLATE§，PageSlugService）。
 */
class SeoServiceTest {
    private HttpServer server;
    private SeoService seo;
    private final ObjectMapper mapper = new ObjectMapper();
    private static final String BASE = "https://www.example.com";
    private final java.util.concurrent.atomic.AtomicInteger siteConfigStatus = new java.util.concurrent.atomic.AtomicInteger(200);

    @BeforeEach
    void start() throws IOException {
        CacheService cache = new CacheService(new InMemoryCache(), mapper, 300);
        server = HttpServer.create(new InetSocketAddress(0), 0);
        int port = server.getAddress().getPort();
        // site-config 端点（SiteConfigService 读）；缺 site-config 时返回 404（如 legacy 真实站）
        server.createContext("/api/site-configs", exchange -> {
            int code = siteConfigStatus.get();
            String body = code == 404
                ? "{\"data\":null,\"error\":{\"status\":404,\"name\":\"NotFoundError\",\"message\":\"Not Found\",\"details\":{}}}"
                : "{\"data\":[{\"site\":\"default\",\"defaultLocale\":\"en\","
                + "\"supportedLocales\":[\"en\",\"zh-Hans\"],\"brandName\":\"Example Tech\","
                + "\"domain\":\"https://www.example.com\",\"seoTitle\":\"Example Cross-border Independent Site Engineering\"}]}";
            byte[] raw = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, raw.length);
            exchange.getResponseBody().write(raw);
            exchange.close();
        });
        // pages 端点（PageSlugService 读）
        server.createContext("/api/pages", exchange -> {
            String body = "{\"data\":["
                + "{\"documentId\":\"p1\",\"slug\":\"home\",\"locale\":\"en\",\"updatedAt\":\"2026-08-01T10:00:00.000Z\"},"
                + "{\"documentId\":\"p2\",\"slug\":\"about\",\"locale\":\"en\",\"updatedAt\":\"2026-08-02T10:00:00.000Z\"},"
                + "{\"documentId\":\"p3\",\"slug\":\"home\",\"locale\":\"zh-Hans\",\"updatedAt\":\"2026-08-03T10:00:00.000Z\"}"
                + "]}";
            byte[] raw = body.getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, raw.length);
            exchange.getResponseBody().write(raw);
            exchange.close();
        });
        server.start();
        SectionRegistry sections = new SectionRegistry(Map.of("page", Section.TEMPLATE, "site-config", Section.SYSTEM));
        SiteConfigService siteConfig = new SiteConfigService(
            new StrapiClient("http://localhost:" + port, "test-token"), sections, cache, mapper);
        PageSlugService pageSlugs = new PageSlugService(
            new StrapiClient("http://localhost:" + port, "test-token"), sections, cache, mapper);
        seo = new SeoService(siteConfig, pageSlugs, BASE, "default", mapper);
    }

    @AfterEach
    void stop() { server.stop(0); }

    /** 用指定 baseUrl（+ 可选 fake site-config）构造 SeoService，复用本测试的 pages fixture server。 */
    private SeoService seoWith(String baseUrl, SiteConfigService cfg) {
        int port = server.getAddress().getPort();
        CacheService cache = new CacheService(new InMemoryCache(), mapper, 300);
        SectionRegistry sections = new SectionRegistry(Map.of("page", Section.TEMPLATE, "site-config", Section.SYSTEM));
        SiteConfigService effective = cfg != null ? cfg : new SiteConfigService(
            new StrapiClient("http://localhost:" + port, "test-token"), sections, cache, mapper);
        PageSlugService pageSlugs = new PageSlugService(
            new StrapiClient("http://localhost:" + port, "test-token"), sections, cache, mapper);
        return new SeoService(effective, pageSlugs, baseUrl, "default", mapper);
    }

    @Test
    void organizationJsonLdIsValidJsonLdScript() throws Exception {
        String block = seo.organizationJsonLd();
        assertTrue(block.startsWith("<script type=\"application/ld+json\">"), "应输出 ld+json script 块");
        assertTrue(block.endsWith("</script>"));
        String json = block.substring("<script type=\"application/ld+json\">".length(),
            block.length() - "</script>".length());
        JsonNode node = mapper.readTree(json);
        assertEquals("https://schema.org", node.get("@context").asText());
        assertEquals("Organization", node.get("@type").asText());
        assertEquals("Example Tech", node.get("name").asText());
        assertEquals("https://www.example.com", node.get("url").asText());
    }

    @Test
    void siteOverloadUsesGivenSite() throws Exception {
        // fake SiteConfigService 按 site 返回不同 brandName（多租户 OCP）
        SiteConfigService fakeCfg = new SiteConfigService(null, null, null, null) {
            @Override
            public SiteConfiguration getSiteConfig(String site) {
                if ("hose".equals(site)) {
                    return new SiteConfiguration("hose", "en", List.of("en"), "HosePro", "",
                        "Hose SEO", Map.of(), "standard", null, "local", null, null);
                }
                if ("adapter".equals(site)) {
                    return new SiteConfiguration("adapter", "en", List.of("en"), "AdapterWorks", "",
                        "Adapter SEO", Map.of(), "standard", null, "local", null, null);
                }
                return SiteConfiguration.defaults(site);
            }
        };
        SeoService perSite = new SeoService(fakeCfg, null, BASE, "default", mapper);
        assertTrue(perSite.organizationJsonLd("hose").contains("HosePro"), "hose 站应输出 HosePro brand");
        assertTrue(perSite.organizationJsonLd("adapter").contains("AdapterWorks"), "adapter 站应输出 AdapterWorks brand");
        // 无参版本委托字段 site（default → Example）
        assertTrue(perSite.organizationJsonLd().contains("Example"), "无参版本应回退字段 site(default) 的 Example");
    }

    @Test
    void llmsTxtContainsTitleAndPageLinks() {
        String txt = seo.llmsTxt();
        assertTrue(txt.contains("Example Tech"), "llms.txt 应含站点名");
        assertTrue(txt.contains("Example Cross-border Independent Site Engineering"), "llms.txt 应含 SEO 标题/摘要");
        assertTrue(txt.contains("https://www.example.com/en/home"), "llms.txt 应含关键页面链接");
        assertTrue(txt.contains("https://www.example.com/zh-Hans/home"), "llms.txt 应含多语言页面链接");
    }

    @Test
    void sitemapUrlsetHasLocAndHreflangAlternates() {
        List<PageSlugService.PageRef> pages = List.of(
            new PageSlugService.PageRef("p1", "home", "en", "2026-08-01T10:00:00.000Z"),
            new PageSlugService.PageRef("p3", "home", "zh-Hans", "2026-08-03T10:00:00.000Z"),
            new PageSlugService.PageRef("p2", "about", "en", "2026-08-02T10:00:00.000Z"));
        String xml = seo.sitemapUrlset(pages);
        assertTrue(xml.contains("<urlset"), "sitemap 应含 <urlset>");
        assertTrue(xml.contains("<loc>https://www.example.com/en/home</loc>"), "应含页面 loc");
        assertTrue(xml.contains("hreflang=\"en\""), "应含 xhtml:hreflang 备用");
        assertTrue(xml.contains("hreflang=\"zh-Hans\""), "应含多语言 hreflang 备用");
        assertTrue(xml.contains("<lastmod>2026-08-01</lastmod>"), "应含 lastmod（日期截断）");
        // 仅含实际存在的语言变体（无空白 locale → 不输出 x-default）
        assertFalse(xml.contains("x-default"), "全有 locale 时不应输出 x-default");
    }

    @Test
    void sitemapStillEnumeratesPagesWhenSiteConfigMissing() {
        // legacy 真实站无 site-config（/api/site-configs 404）→ sitemap 必须仍按 pages 枚举出 URL，而非空 urlset
        siteConfigStatus.set(404);
        String xml = seo.sitemapXml();
        assertTrue(xml.contains("<urlset"), "缺 site-config 时仍应输出 <urlset>");
        assertTrue(xml.contains("<loc>https://www.example.com/en/home</loc>"), "缺 site-config 时仍应含页面 URL");
        assertTrue(xml.contains("<loc>https://www.example.com/en/about</loc>"), "缺 site-config 时仍应含多个页面 URL");
    }

    @Test
    void sitemapUrlsetEscapesXmlSpecialCharsInSlug() {
        String xml = seo.sitemapUrlset(List.of(
            new PageSlugService.PageRef("p1", "a&b<c", "en", null)));
        assertTrue(xml.contains("a&amp;b&lt;c"), "slug 特殊字符应转义");
    }

    @Test
    void sitemapAndLlmsUseSiteDomainOverBaseUrl() {
        // 复现 P0-3：baseUrl=localhost，但 site-config.domain 是真实域名 → 应输出域名而非 baseUrl
        SeoService buggy = seoWith("http://localhost:18080", null);
        String xml = buggy.sitemapXml();
        assertTrue(xml.contains("<loc>https://www.example.com/en/home</loc>"), "sitemap loc 应用站点 domain 而非 baseUrl");
        assertFalse(xml.contains("localhost"), "sitemap 不应含 localhost baseUrl");
        String txt = buggy.llmsTxt();
        assertTrue(txt.contains("https://www.example.com/en/home"), "llms.txt 链接应用站点 domain 而非 baseUrl");
        assertFalse(txt.contains("localhost"), "llms.txt 不应含 localhost baseUrl");
    }

    @Test
    void bareDomainGetsHttpsScheme() {
        // seed 存的是裸域名（无 scheme）→ 输出应归一化为 https:// 前缀
        SiteConfigService fakeCfg = new SiteConfigService(null, null, null, null) {
            @Override
            public SiteConfiguration getSiteConfig(String site) {
                return new SiteConfiguration("default", "en", List.of("en"), "Example Tech", "example.com",
                    "SEO", Map.of(), "standard", null, "local", null, null);
            }
        };
        SeoService perSite = seoWith("http://localhost:18080", fakeCfg);
        assertTrue(perSite.sitemapXml().contains("<loc>https://example.com/en/home</loc>"),
            "裸域名应归一化为 https:// 前缀");
        assertTrue(perSite.organizationJsonLd().contains("https://example.com"),
            "JSON-LD url 应用归一化域名");
    }
}