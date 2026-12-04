package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import com.mckay.engine.datasource.SourceType;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.PageLayout;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * LayoutService：page-layout 按 locale 选取（exact-locale > 默认 default:true > 首条 > null），
 * load 受 SectionRegistry 分区 gate（非 TEMPLATE 抛 IllegalArgumentException），失败/空降级。
 */
class LayoutServiceTest {
    private HttpServer server;
    private CacheService cache;
    private LayoutService layoutService;
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<Integer> status = new AtomicReference<>(200);
    // ui-components 回退源：page-layout 缺失时组装整页骨架用。
    private final AtomicReference<String> uiBody = new AtomicReference<>();
    private final AtomicReference<Integer> uiStatus = new AtomicReference<>(200);

    @BeforeEach
    void start() throws IOException {
        cache = new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/page-layouts", exchange -> {
            int code = status.get();
            String payload = body.get();
            byte[] raw = (payload == null ? "{\"data\":[]}" : payload).getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, raw.length);
            exchange.getResponseBody().write(raw);
            exchange.close();
        });
        server.createContext("/api/ui-components", exchange -> {
            int code = uiStatus.get();
            String payload = uiBody.get();
            byte[] raw = (payload == null ? "{\"data\":[]}" : payload).getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, raw.length);
            exchange.getResponseBody().write(raw);
            exchange.close();
        });
        server.start();
        // 默认分区：page-layout=TEMPLATE（引擎 TEMPLATE 段）
        SectionRegistry template = new SectionRegistry(Map.of("page-layout", Section.TEMPLATE));
        layoutService = new LayoutService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            template, cache, new ObjectMapper());
    }

    @AfterEach
    void stop() { server.stop(0); }

    private void stubPageLayouts(String json) { body.set(json); status.set(200); }

    private static String layoutRow(String documentId, String name, String locale, boolean def, String templateCode) {
        return "{\"documentId\":\"" + documentId + "\",\"name\":\"" + name + "\",\"locale\":\""
            + (locale == null ? "" : locale) + "\",\"default\":" + def + ",\"templateCode\":\""
            + templateCode + "\",\"dataSources\":[]}";
    }

    @Test
    void exactLocaleWins() {
        // 多行：en 行 + zh-Hans 行 + default 行 → en 请求命中 en 行（非 default）。
        stubPageLayouts("{\"data\":["
            + layoutRow("l1", "default-layout", null, true, "<html>D</html>") + ","
            + layoutRow("l2", "en-layout", "en", false, "<html>EN</html>") + ","
            + layoutRow("l3", "zh-layout", "zh-Hans", false, "<html>ZH</html>")
            + "],\"meta\":{}}");
        PageLayout layout = layoutService.getLayoutForLocale("en");
        assertNotNull(layout);
        assertEquals("en-layout", layout.name(), "exact locale 应优先于 default 行");
        assertEquals("<html>EN</html>", layout.templateCode());
    }

    @Test
    void defaultFlagFallsBackWhenNoExactLocale() {
        // 无 zh-Hans 行 → 回退 default:true 行。
        stubPageLayouts("{\"data\":["
            + layoutRow("l1", "default-layout", null, true, "<html>D</html>") + ","
            + layoutRow("l2", "en-layout", "en", false, "<html>EN</html>")
            + "],\"meta\":{}}");
        PageLayout layout = layoutService.getLayoutForLocale("zh-Hans");
        assertNotNull(layout);
        assertEquals("default-layout", layout.name(), "无 exact locale → 用 default:true 行");
    }

    @Test
    void firstRowWhenNoExactAndNoDefault() {
        // 无 exact locale 也无 default:true → 取首条。
        stubPageLayouts("{\"data\":["
            + layoutRow("l1", "fr-layout", "fr", false, "<html>FR</html>") + ","
            + layoutRow("l2", "de-layout", "de", false, "<html>DE</html>")
            + "],\"meta\":{}}");
        PageLayout layout = layoutService.getLayoutForLocale("en");
        assertNotNull(layout);
        assertEquals("fr-layout", layout.name(), "无 exact/default → 首条兜底");
    }

    @Test
    void emptyDataReturnsNull() {
        stubPageLayouts("{\"data\":[],\"meta\":{}}");
        assertNull(layoutService.getLayoutForLocale("en"));
    }

    @Test
    void httpErrorFallsBackToNullNotThrows() {
        // HTTP 500 → 降级 null（boot/render 永不抛）。
        status.set(500);
        assertNull(layoutService.getLayoutForLocale("en"), "Strapi 不可达 → null 而非抛异常");
    }

    // ---- ui-components 回退（legacy 模式：无 page-layout 集合）----

    /** legacy 式页面：page-layout 集合 404（HTTP 404）但 ui-components 有 SEOHeader/SiteHeader/SiteFooter →
     * 回退组装完整整页骨架（head/header/footer + 内容槽），不再内容块直出。 */
    @Test
    void fallbackAssemblesSkeletonFromUiComponentsWhenPageLayoutMissing() {
        // page-layout：HTTP 404（legacy 无该集合）→ load 降级空 → 触发 ui-components 回退。
        status.set(404);
        uiBody.set("{\"data\":["
            + "{\"ComponentID\":\"SEOHeader\",\"TemplateCode\":\"<title>T</title>\"},"
            + "{\"ComponentID\":\"SiteHeader\",\"TemplateCode\":\"<div class=\\\"top-box\\\">H</div>\"},"
            + "{\"ComponentID\":\"SiteFooter\",\"TemplateCode\":\"<div class=\\\"footer-box\\\">F</div>\"}"
            + "]}");
        PageLayout layout = layoutService.getLayoutForLocale("en");
        assertNotNull(layout, "无 page-layout 但有 ui-components → 应组装骨架而非 null");
        String tpl = layout.templateCode();
        assertNotNull(tpl);
        assertTrue(tpl.startsWith("<html>"), "骨架应含 <html>");
        // 自定义标签 = ComponentID 小写（ComponentReplacer 按小写 tagName 匹配 components map 小写 key）。
        assertTrue(tpl.contains("<head><seoheader/></head>"), "head 应放 SEO 组件(seoheader), got: " + tpl);
        assertTrue(tpl.contains("<siteheader/>"), "body 前部应放 header 组件(siteheader)");
        assertTrue(tpl.contains("<sitefooter/>"), "body 后部应放 footer 组件(sitefooter)");
        assertTrue(tpl.contains("<page/>"), "骨架应保留内容槽位 <page/> 供页面内容块注入");
        assertTrue(tpl.endsWith("</body></html>"), "骨架应闭合 <body></html>");
    }

    @Test
    void fallbackBuildsSkeletonWithoutOptionalComponents() {
        // 只提供 header，无 SEO/footer → 骨架仍含 header + 空/紧凑 head/body，且保留 <page/>。
        status.set(404);
        uiBody.set("{\"data\":["
            + "{\"ComponentID\":\"SiteHeader\",\"TemplateCode\":\"<div>H</div>\"}"
            + "]}");
        PageLayout layout = layoutService.getLayoutForLocale("en");
        assertNotNull(layout);
        String tpl = layout.templateCode();
        assertTrue(tpl.contains("<siteheader/>"));
        assertFalse(tpl.contains("seo"), "无 SEO 组件 → 骨架不应含 seo 标签, got: " + tpl);
        assertContainsPageSlot(tpl);
        assertTrue(tpl.startsWith("<html>") && tpl.endsWith("</body></html>"), "骨架仍应为完整文档");
    }

    private static void assertContainsPageSlot(String tpl) {
        assertTrue(tpl.contains("<page/>"), "骨架必须保留 <page/> 槽位, got: " + tpl);
    }

    @Test
    void noUiComponentsReturnsNull() {
        // page-layout 空 + ui-components 空（或 404）→ 仍降级 null（内容块直出，行为不变）。
        stubPageLayouts("{\"data\":[],\"meta\":{}}");
        uiBody.set("{\"data\":[],\"meta\":{}}");
        assertNull(layoutService.getLayoutForLocale("en"));
    }

    @Test
    void uiComponentsHttpErrorReturnsNull() {
        // ui-components 读取失败（HTTP 500）→ 回退也无法组装 → null（不抛）。
        status.set(404);
        uiStatus.set(500);
        assertNull(layoutService.getLayoutForLocale("en"));
    }

    @Test
    void realPageLayoutStillWinsOverUiComponents() {
        // 有真实 page-layout 行 → 走 select 正常逻辑，回退不触发。
        stubPageLayouts("{\"data\":["
            + layoutRow("l1", "en-layout", "en", false, "<html>EN</html>")
            + "],\"meta\":{}}");
        uiBody.set("{\"data\":["
            + "{\"ComponentID\":\"SiteHeader\",\"TemplateCode\":\"<div>H</div>\"}"
            + "]}");
        PageLayout layout = layoutService.getLayoutForLocale("en");
        assertNotNull(layout);
        assertEquals("en-layout", layout.name(), "page-layout 存在 → 不应触发 ui-components 回退");
        assertEquals("<html>EN</html>", layout.templateCode());
    }

    @Test
    void loadGatedWhenNotTemplateSection() {
        // page-layout 分区非 TEMPLATE → load 抛 IllegalArgumentException（配置错误 fail-closed）。
        SectionRegistry nonTemplate = new SectionRegistry(Map.of("page-layout", Section.BUSINESS));
        LayoutService svc = new LayoutService(
            new StrapiClient("http://localhost:" + server.getAddress().getPort(), "test-token"),
            nonTemplate, cache, new ObjectMapper());
        assertThrows(IllegalArgumentException.class, () -> svc.getLayoutForLocale("en"),
            "page-layout 必须 TEMPLATE 段，否则抛配置错误");
    }

    @Test
    void parsesLayoutDataSources() {
        // 布局携带结构化 dataSource（如 site-header 绑定的分类数据）→ 解析进 PageLayout.dataSources。
        stubPageLayouts("{\"data\":[{"
            + "\"documentId\":\"l1\",\"name\":\"demo-layout\",\"locale\":null,\"default\":true,"
            + "\"templateCode\":\"<html>D</html>\","
            + "\"dataSources\":[{\"id\":7,\"sourceType\":\"COLLECTION\",\"collectionName\":\"product\","
            + "\"fields\":[{\"fieldName\":\"name\",\"alias\":null}],"
            + "\"filters\":[],\"sort\":[],\"pagination\":null,"
            + "\"referenceIdentitySymbol\":\"layoutProducts\",\"currentObjectId\":null}]"
            + "}],\"meta\":{}}");
        PageLayout layout = layoutService.getLayoutForLocale("en");
        assertNotNull(layout);
        assertEquals(1, layout.dataSources().size());
        assertEquals("layoutProducts", layout.dataSources().get(0).referenceIdentitySymbol());
        assertEquals(SourceType.COLLECTION, layout.dataSources().get(0).sourceType());
    }
}