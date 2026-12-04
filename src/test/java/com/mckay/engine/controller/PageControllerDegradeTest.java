package com.mckay.engine.controller;

import com.mckay.engine.model.SiteConfiguration;
import com.mckay.engine.service.DeviceService;
import com.mckay.engine.service.PageRenderer;
import com.mckay.engine.service.PlanService;
import com.mckay.engine.service.SiteConfigService;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 降级（Task 4）：过期 → footer 通知注入 + multi-language 缺失 → locale 门控到 defaultLocale。 */
class PageControllerDegradeTest {

    private static PlanService.Entitlement expiredEntitlement() {
        return new PlanService.Entitlement("basic", true, List.of(), Map.of(), "Your plan has expired");
    }

    private static PlanService.Entitlement activeEntitlement() {
        return new PlanService.Entitlement("standard", false, List.of("multi-language"), Map.of(), "");
    }

    @Test
    void expiredInjectsNoticeIntoHtml() {
        PageController ctrl = new PageController((PageRenderer) null);
        String out = ctrl.injectNoticeIfDegraded("<html><body>x</body></html>", expiredEntitlement());
        assertTrue(out.contains("Your plan has expired"), "过期应注入通知文案，实际: " + out);
        assertTrue(out.contains("plan-degraded-notice"), "应含 plan-degraded-notice 容器，实际: " + out);
        assertTrue(out.indexOf("plan-degraded-notice") < out.indexOf("</body>"),
            "通知应注入在 </body> 之前，实际: " + out);
    }

    @Test
    void activeDoesNotInject() {
        PageController ctrl = new PageController((PageRenderer) null);
        String html = "<html><body>x</body></html>";
        assertEquals(html, ctrl.injectNoticeIfDegraded(html, activeEntitlement()),
            "活跃 entitlement 应原样返回，不改写 html");
    }

    @Test
    void nullOrEmptyNoticeDoesNotInject() {
        PageController ctrl = new PageController((PageRenderer) null);
        String html = "<html><body>x</body></html>";
        // 过期但无 notice → 原样
        PlanService.Entitlement noNotice = new PlanService.Entitlement("basic", true, List.of(), Map.of(), null);
        assertEquals(html, ctrl.injectNoticeIfDegraded(html, noNotice));
        // 无 </body> → 追加到末尾
        PlanService.Entitlement exp = expiredEntitlement();
        String out = ctrl.injectNoticeIfDegraded("<html>x</html>", exp);
        assertTrue(out.endsWith("</div>"));
        assertTrue(out.contains("Your plan has expired"));
    }

    /** locales 配额门控：quota≤1 → 仅 defaultLocale；quota>1 → 取 supportedLocales 前 quota 个。 */
    @Test
    void supportedLocaleGatesOnLocalesQuota() {
        SiteConfigService cfgSvc = new SiteConfigService(null, null, null, null) {
            @Override public SiteConfiguration getSiteConfig(String site) {
                return new SiteConfiguration("", "en", List.of("en", "zh-Hans"),
                    "", "", "", Map.of(), "standard", null, "local", null, null);
            }
        };
        // 配额 1（缺失）→ 仅默认 locale
        PlanService quota1 = new PlanService(null, null, null, null) {
            @Override public PlanService.Entitlement entitlement(String site) {
                return new PlanService.Entitlement("basic", false, List.of(), Map.of(), "");
            }
        };
        PageController single = new PageController((PageRenderer) null, null, "",
            new DeviceService(), cfgSvc, null, quota1);
        assertEquals(404, single.routeLocale("zh-Hans", HttpRequest.GET("/zh-Hans")).getStatus().getCode(),
            "配额 1 时非默认 locale 应 404");
        assertEquals(301, single.routeLocale("en", HttpRequest.GET("/en")).getStatus().getCode(),
            "配额 1 时默认 locale 仍放行");

        // 配额 2 → 非默认 locale 放行
        PlanService quota2 = new PlanService(null, null, null, null) {
            @Override public PlanService.Entitlement entitlement(String site) {
                return new PlanService.Entitlement("standard", false, List.of(), Map.of("locales", 2), "");
            }
        };
        PageController multi = new PageController((PageRenderer) null, null, "",
            new DeviceService(), cfgSvc, null, quota2);
        assertEquals(301, multi.routeLocale("zh-Hans", HttpRequest.GET("/zh-Hans")).getStatus().getCode(),
            "配额 2 时非默认 locale 应放行");
    }

    /** downgrade：supportedLocales 5 个但配额 2 → 只放行前 2 个。 */
    @Test
    void supportedLocaleCapsToQuotaOnDowngrade() {
        SiteConfigService cfgSvc = new SiteConfigService(null, null, null, null) {
            @Override public SiteConfiguration getSiteConfig(String site) {
                return new SiteConfiguration("", "en", List.of("en", "zh-Hans", "es", "ja", "de"),
                    "", "", "", Map.of(), "premium", null, "local", null, null);
            }
        };
        PlanService quota2 = new PlanService(null, null, null, null) {
            @Override public PlanService.Entitlement entitlement(String site) {
                return new PlanService.Entitlement("standard", false, List.of(), Map.of("locales", 2), "");
            }
        };
        PageController ctrl = new PageController((PageRenderer) null, null, "",
            new DeviceService(), cfgSvc, null, quota2);
        assertEquals(301, ctrl.routeLocale("zh-Hans", HttpRequest.GET("/zh-Hans")).getStatus().getCode(), "前 2 个之一应放行");
        assertEquals(404, ctrl.routeLocale("es", HttpRequest.GET("/es")).getStatus().getCode(), "超配的第 3 个应 404");
    }

    /** 动态渲染路径（renderPage，非静态快照）在过期时也应注入 footer 通知。 */
    @Test
    void dynamicRenderGetsNoticeOnExpiry() {
        PageRenderer fakeRenderer = new PageRenderer(
            (com.mckay.engine.service.StrapiDataService) null,
            (com.mckay.engine.datasource.DataSourceExecutor) null,
            (com.mckay.engine.render.TemplateEngine) null) {
            @Override public String render(String locale, String slug, Map<String, String> queryParams,
                                           String site, String itemSlug, Map<String, Object> deviceContext) {
                return "<html><body>dynamic</body></html>";
            }
        };
        PlanService expiredPlan = new PlanService(null, null, null, null) {
            @Override public PlanService.Entitlement entitlement(String site) {
                return expiredEntitlement();
            }
        };
        PageController ctrl = new PageController(fakeRenderer, null, "", new DeviceService(), null, null, expiredPlan);
        String html = ctrl.renderPage("en", "home", Map.of(), "site");
        assertNotNull(html);
        assertTrue(html.contains("Your plan has expired"),
            "动态渲染（renderPage）过期时应注入通知，实际: " + html);
    }

    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path tempDir;

    /** 静态快照路径（route() 的 static 优先分支）也应在过期时注入 footer 通知。 */
    @Test
    void staticSnapshotGetsNoticeOnExpiry() throws Exception {
        java.nio.file.Files.createDirectories(tempDir.resolve("en"));
        java.nio.file.Files.write(tempDir.resolve("en/snap.html"),
            "<html><body>snapshot</body></html>".getBytes());

        PlanService expiredPlan = new PlanService(null, null, null, null) {
            @Override public PlanService.Entitlement entitlement(String site) {
                return expiredEntitlement();
            }
        };
        // siteConfigService=null → supportedLocale 放行；planService 过期 → 快照注入通知
        PageController ctrl = new PageController(null,
            new com.mckay.engine.service.StaticFileService(tempDir.toString()), "",
            new DeviceService(), null, null, expiredPlan);

        HttpResponse<String> resp = ctrl.route("en", "snap", HttpRequest.GET("/en/snap"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.body().contains("Your plan has expired"),
            "静态快照在过期时也应注入通知，实际: " + resp.body());
    }
}
