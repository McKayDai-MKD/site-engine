package com.mckay.engine.controller;

import com.mckay.engine.model.SiteConfiguration;
import com.mckay.engine.service.DeviceService;
import com.mckay.engine.service.PageRenderer;
import com.mckay.engine.service.PlanService;
import com.mckay.engine.service.SiteConfigService;
import com.mckay.engine.service.SiteResolver;
import com.mckay.engine.service.StaticFileResult;
import com.mckay.engine.service.StaticFileService;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import jakarta.inject.Inject;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** HTTP 页面端点：GET /{locale}/{slug} → HTML。静态快照优先，无则动态渲染。
 *  多语言路由（§10 增强）：GET / → 重定向 defaultLocale/home；GET /{locale} → 重定向 /{locale}/home；
 *  不支持 locale → 404（受 site-config supportedLocales 约束；无 site-config 时不过滤，向后兼容）。 */
@Controller
public class PageController {
    private final PageRenderer renderer;
    private final StaticFileService staticFileService; // null = 跳过静态优先（测试）
    private final DeviceService deviceService;
    private final String site;                          // 回退 site（cms.site，单站模式）
    private final SiteResolver siteResolver;            // 解析策略（Composite 或 Fixed；null=单站向后兼容）
    private final SiteConfigService siteConfigService;  // null = 不过滤 locale（测试/无 site-config）
    private final PlanService planService;              // null = 无降级（测试/向后兼容）

    /** 测试/便捷构造：无静态优先 + 无 site。 */
    public PageController(PageRenderer renderer) {
        this(renderer, null, "", new DeviceService(), null, null, null);
    }

    /** 测试便捷构造：带静态优先服务，site 为空串。 */
    public PageController(PageRenderer renderer, StaticFileService staticFileService) {
        this(renderer, staticFileService, "", new DeviceService(), null, null, null);
    }

    @Inject
    public PageController(PageRenderer renderer,
                          StaticFileService staticFileService,
                          @io.micronaut.context.annotation.Value("${cms.site:}") String site,
                          SiteConfigService siteConfigService,
                          SiteResolver siteResolver,
                          PlanService planService) {
        this(renderer, staticFileService, site == null ? "" : site, new DeviceService(), siteConfigService, siteResolver, planService);
    }

    /** 全参构造：测试可注入 DeviceService / SiteConfigService / SiteResolver（无 PlanService，向后兼容）。 */
    public PageController(PageRenderer renderer, StaticFileService staticFileService, String site,
                          DeviceService deviceService, SiteConfigService siteConfigService,
                          SiteResolver siteResolver) {
        this(renderer, staticFileService, site, deviceService, siteConfigService, siteResolver, null);
    }

    /** 全参构造 + PlanService：降级（locale 门控 + footer 注入）。 */
    public PageController(PageRenderer renderer, StaticFileService staticFileService, String site,
                          DeviceService deviceService, SiteConfigService siteConfigService,
                          SiteResolver siteResolver, PlanService planService) {
        this.renderer = renderer;
        this.staticFileService = staticFileService;
        this.site = site == null ? "" : site;
        this.deviceService = deviceService;
        this.siteConfigService = siteConfigService;
        this.siteResolver = siteResolver;
        this.planService = planService;
    }

    /** 按请求解析 site：SiteResolver 结果优先，无则回退 cms.site 默认。 */
    private String resolveSite(HttpRequest<?> request) {
        return SiteResolver.resolveOr(siteResolver, request, site);
    }

    /** 可测方法：渲染页面。missing → null（route 层转 404）。 */
    public String renderPage(String locale, String slug, Map<String, String> queryParams, String site) {
        return renderPage(locale, slug, queryParams, site, DeviceService.desktopContext());
    }

    /** 可测方法：渲染页面 + 设备上下文（§17.2 ③）。 */
    public String renderPage(String locale, String slug, Map<String, String> queryParams, String site,
                             Map<String, Object> deviceContext) {
        String html = renderer.render(locale, slug, queryParams, site, null, deviceContext);
        return (html != null && planService != null)
            ? injectNoticeIfDegraded(html, planService.entitlement(site))
            : html;
    }

    /** 可测方法：渲染详情页（FromSlug）。itemSlug → SINGLE_OBJECT currentObjectId 解析。missing → null。 */
    public String renderDetailPage(String locale, String slug, String itemSlug, Map<String, String> queryParams, String site) {
        return renderDetailPage(locale, slug, itemSlug, queryParams, site, DeviceService.desktopContext());
    }

    /** 可测方法：渲染详情页 + 设备上下文。 */
    public String renderDetailPage(String locale, String slug, String itemSlug, Map<String, String> queryParams,
                                   String site, Map<String, Object> deviceContext) {
        String html = renderer.render(locale, slug, queryParams, site, itemSlug, deviceContext);
        return (html != null && planService != null)
            ? injectNoticeIfDegraded(html, planService.entitlement(site))
            : html;
    }

    /** 降级：过期时在 </body> 前注入 plan-degraded-notice 横幅；未过期/无 notice/无 body → 原样返回。 */
    public String injectNoticeIfDegraded(String html, PlanService.Entitlement ent) {
        if (html == null || ent == null || !ent.expired()) return html;
        String notice = ent.degradedNotice();
        if (notice == null || notice.isEmpty()) return html;
        String bar = "<div class=\"plan-degraded-notice\">" + notice + "</div>";
        int idx = html.toLowerCase().lastIndexOf("</body>");
        return idx < 0 ? html + bar : html.substring(0, idx) + bar + html.substring(idx);
    }

    /** GET /：无 locale → 重定向到 /{defaultLocale}/home。 */
    @Get("/")
    public HttpResponse<String> routeRoot(HttpRequest<?> request) {
        return HttpResponse.redirect(URI.create("/" + defaultLocale(resolveSite(request)) + "/home"));
    }

    /** GET /{locale}（仅 locale，无 slug）→ 受支持则重定向 /{locale}/home；不支持 → 404。 */
    @Get("/{locale}")
    public HttpResponse<String> routeLocale(@PathVariable String locale, HttpRequest<?> request) {
        String site = resolveSite(request);
        if (!supportedLocale(locale, site)) {
            return HttpResponse.notFound();
        }
        return HttpResponse.redirect(URI.create("/" + locale + "/home"));
    }

    /** 详情页路由（FromSlug）：GET /{locale}/{slug}/{itemSlug} → 渲染当前条目，无快照（详情页必动态）。 */
    @Get("/{locale}/{slug}/{itemSlug}")
    public HttpResponse<String> routeDetail(@PathVariable String locale, @PathVariable String slug,
                                            @PathVariable String itemSlug, HttpRequest<?> request) {
        String site = resolveSite(request);
        if (!supportedLocale(locale, site)) {
            return HttpResponse.notFound();
        }
        Map<String, String> params = request.getParameters().asMap().entrySet().stream()
            .filter(e -> !e.getValue().isEmpty())
            .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().get(0)));
        Map<String, Object> device = deviceService.detect(request);
        String html = renderDetailPage(locale, slug, itemSlug, params, site, device);
        return html == null
            ? HttpResponse.notFound()
            : HttpResponse.ok(html).contentType("text/html; charset=UTF-8");
    }

    @Get("/{locale}/{slug}")
    public HttpResponse<String> route(@PathVariable String locale, @PathVariable String slug, HttpRequest<?> request) {
        String site = resolveSite(request);
        if (!supportedLocale(locale, site)) {
            return HttpResponse.notFound();
        }
        Map<String, String> params = request.getParameters().asMap().entrySet().stream()
            .filter(e -> !e.getValue().isEmpty())
            .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().get(0)));
        Map<String, Object> device = deviceService.detect(request);

        // 静态优先：仅无 query 参数时查快照（带参请求必须走动态渲染，
        // 否则 filter-driven 页面会被默认快照错误覆盖）。多租户（P4）：site 非空 → 快照按 {site} 目录作用域，
        // 避免共用 wwwroot 时跨站串快照；site 空 → 保持旧 {locale}/{slug}.html（单站向后兼容）。
        if (staticFileService != null && params.isEmpty()) {
            String snapPath = (site == null || site.isEmpty())
                ? locale + "/" + slug + ".html"
                : site + "/" + locale + "/" + slug + ".html";
            StaticFileResult snapshot = staticFileService.processStaticFile(snapPath);
            if (snapshot.success()) {
                try {
                    String html = Files.readString(Paths.get(snapshot.filePath()));
                    if (planService != null) {
                        html = injectNoticeIfDegraded(html, planService.entitlement(site));
                    }
                    return HttpResponse.ok(html).contentType("text/html; charset=UTF-8");
                } catch (IOException ignored) {
                    // 读失败 → 落动态渲染
                }
            }
        }

        String html = renderPage(locale, slug, params, site, device);
        return html == null
            ? HttpResponse.notFound()
            : HttpResponse.ok(html).contentType("text/html; charset=UTF-8");
    }

    /** 缺省 locale：无 site-config / 未定义 → "en"。 */
    private String defaultLocale(String site) {
        SiteConfiguration cfg = currentConfig(site);
        if (cfg != null && cfg.defaultLocale() != null && !cfg.defaultLocale().isEmpty()) {
            return cfg.defaultLocale();
        }
        return "en";
    }

    /** locale 是否受支持：无 site-config → 放行（向后兼容）。
     *  配额门控：planService 存在 → 按 entitlement.localesQuota() 门控；
     *  quota≤1 → 仅 defaultLocale；quota>1 → 取 supportedLocales 前 quota 个（防 downgrade 超配）。 */
    private boolean supportedLocale(String locale, String site) {
        SiteConfiguration cfg = currentConfig(site);
        if (cfg == null) return true;
        if (planService != null) {
            PlanService.Entitlement ent = planService.entitlement(site);
            if (ent != null) {
                int quota = ent.localesQuota();
                if (quota <= 1) return locale.equals(defLocale(cfg));
                return capLocales(cfg, quota).contains(locale);
            }
        }
        List<String> supported = cfg.supportedLocales();
        if (supported == null || supported.isEmpty()) return true;
        return supported.contains(locale);
    }

    private static String defLocale(SiteConfiguration cfg) {
        return (cfg.defaultLocale() == null || cfg.defaultLocale().isEmpty()) ? "en" : cfg.defaultLocale();
    }

    private static List<String> capLocales(SiteConfiguration cfg, int quota) {
        List<String> supported = cfg.supportedLocales();
        if (supported == null || supported.isEmpty()) return List.of(defLocale(cfg));
        return supported.size() <= quota ? supported : supported.subList(0, quota);
    }

    private SiteConfiguration currentConfig(String site) {
        return siteConfigService == null ? null : siteConfigService.getSiteConfig(site);
    }
}
