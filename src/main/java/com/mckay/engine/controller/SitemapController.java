package com.mckay.engine.controller;

import com.mckay.engine.service.SeoService;
import com.mckay.engine.service.SiteResolver;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import jakarta.inject.Inject;

/**
 * 站点 SEO 端点（设计 §7.2）：多语言站刚需的 sitemap.xml + robots.txt 自动生成。
 * <ul>
 *   <li>GET /sitemap.xml → <urlset> XML（含 xhtml:hreflang 备用，from SeoService）</li>
 *   <li>GET /robots.txt → {baseUrl}/sitemap.xml 指向</li>
 * </ul>
 * baseUrl 由 @Value("${seo.base-url}") 注入 SeoService（引擎对外域名/端口）。
 * 多租户（P4）：sitemap 按请求 Host 解析 site；robots.txt 保持引擎 baseUrl 不变。
 */
@Controller
public class SitemapController {
    private final SeoService seo;
    private final SiteResolver siteResolver; // null = 单站向后兼容（测试）

    /** 测试/单站便捷构造：无 SiteResolver（向后兼容）。 */
    public SitemapController(SeoService seo) {
        this(seo, null);
    }

    /** 全参构造：SiteResolver null 时 site(request) 回退 ""。@Inject 使 Micronaut 注入 SiteResolver（否则用单参构造 → site 恒空 → SEO 输出回退 baseUrl/localhost，P0-3）。 */
    @Inject
    public SitemapController(SeoService seo, SiteResolver siteResolver) {
        this.seo = seo;
        this.siteResolver = siteResolver;
    }

    /** 按请求解析 site：SiteResolver 结果优先，无则回退空串（SeoService 无参版本用字段 site）。 */
    private String site(HttpRequest<?> request) {
        return SiteResolver.resolveOr(siteResolver, request, "");
    }

    /** GET /sitemap.xml → application/xml 的 urlset（全部已发布页面 + 多语言 hreflang）。 */
    @Get("/sitemap.xml")
    public HttpResponse<String> sitemap(HttpRequest<?> request) {
        return HttpResponse.ok(seo.sitemapXml(site(request))).contentType(MediaType.APPLICATION_XML);
    }

    /** GET /robots.txt → 全量放行 + sitemap 指向（多租户：按请求 Host 解析，P4）。 */
    @Get("/robots.txt")
    public HttpResponse<String> robots(HttpRequest<?> request) {
        String body = "User-agent: *\nAllow: /\nSitemap: " + robotsSitemapBase(request) + "/sitemap.xml\n";
        return HttpResponse.ok(body).contentType(MediaType.TEXT_PLAIN);
    }

    /** 无参版本（向后兼容）：用 seo.baseUrl() 拼 sitemap（单站/静态 baseUrl）。 */
    public HttpResponse<String> robots() {
        return robots(HttpRequest.GET("/robots.txt"));
    }

    /** 从请求解析 sitemap 绝对 base：请求 Host 优先（X-Forwarded-Proto 定 scheme，剥离端口），无 Host 回退 seo.baseUrl()。 */
    private String robotsSitemapBase(HttpRequest<?> request) {
        String scheme = request.getHeaders().get("X-Forwarded-Proto");
        if (scheme == null || scheme.isEmpty()) scheme = "http";
        String host = request.getHeaders().get("Host");
        if (host == null || host.isEmpty()) host = request.getHeaders().get("X-Forwarded-Host");
        if (host == null || host.isEmpty()) return seo.baseUrl();
        int colon = host.indexOf(':');
        if (colon > 0) host = host.substring(0, colon);
        return scheme + "://" + host;
    }
}