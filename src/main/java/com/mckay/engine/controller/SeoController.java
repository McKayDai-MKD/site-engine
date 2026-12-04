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
 * SEO/GEO 内容端点（设计 §7.2）：
 * <ul>
 *   <li>GET /llms.txt → text/plain 站点对 AI 的摘要 + 关键页面索引</li>
 *   <li>GET /jsonld → Schema.org Organization 结构化数据 <script> 块（GDO 机器可验证部分）</li>
 * </ul>
 * 多租户（P4）：按请求 Host 解析 site，SeoService 按 site 取站点配置。
 */
@Controller
public class SeoController {
    private final SeoService seo;
    private final SiteResolver siteResolver; // null = 单站向后兼容（测试）

    /** 测试/单站便捷构造：无 SiteResolver（向后兼容）。 */
    public SeoController(SeoService seo) {
        this(seo, null);
    }

    /** 全参构造：SiteResolver null 时 site(request) 回退 ""。@Inject 使 Micronaut 注入 SiteResolver（否则会用单参构造 → site 恒空 → SEO 输出回退 baseUrl/localhost，P0-3）。 */
    @Inject
    public SeoController(SeoService seo, SiteResolver siteResolver) {
        this.seo = seo;
        this.siteResolver = siteResolver;
    }

    /** 按请求解析 site：SiteResolver 结果优先，无则回退空串（SeoService 无参版本用字段 site）。 */
    private String site(HttpRequest<?> request) {
        return SiteResolver.resolveOr(siteResolver, request, "");
    }

    /** GET /llms.txt → 站点 AI 摘要。 */
    @Get("/llms.txt")
    public HttpResponse<String> llmsTxt(HttpRequest<?> request) {
        return HttpResponse.ok(seo.llmsTxt(site(request))).contentType(MediaType.TEXT_PLAIN);
    }

    /** GET /jsonld → Organization 结构化数据块。 */
    @Get("/jsonld")
    public HttpResponse<String> jsonld(HttpRequest<?> request) {
        return HttpResponse.ok(seo.organizationJsonLd(site(request))).contentType(MediaType.APPLICATION_JSON);
    }
}