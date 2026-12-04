package com.mckay.engine.controller;

import com.mckay.engine.model.SiteProfile;
import com.mckay.engine.service.SiteRegistryService;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;

import java.util.List;

/**
 * 站点注册表端点（设计 §19 AI 路由表）：
 * <ul>
 *   <li>GET /internal-api/sites → 已知站点列表（name + defaultLocale + supportedLocales + brandName + domain）</li>
 *   <li>GET /internal-api/sites/{site} → 单个站点档案（含 seoTitle + baseUrl）</li>
 * </ul>
 * 供 AI/运维读"站点路由表"（CMS 站点组合清单）。POJO 返回由 Micronaut 序列化为 JSON。
 */
@Controller
public class SiteController {
    private final SiteRegistryService registry;

    public SiteController(SiteRegistryService registry) {
        this.registry = registry;
    }

    /** GET /internal-api/sites → 全部站点档案 JSON 列表。 */
    @Get("/internal-api/sites")
    public HttpResponse<List<SiteProfile>> listSites() {
        return HttpResponse.ok(registry.listSites());
    }

    /** GET /internal-api/sites/{site} → 单个站点档案；未知站点 404。 */
    @Get("/internal-api/sites/{site}")
    public HttpResponse<SiteProfile> getSite(@PathVariable String site) {
        SiteProfile profile = registry.getSite(site);
        if (profile == null) {
            return HttpResponse.notFound();
        }
        return HttpResponse.ok(profile);
    }
}