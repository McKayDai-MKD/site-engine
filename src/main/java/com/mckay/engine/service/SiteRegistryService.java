package com.mckay.engine.service;

import com.mckay.engine.model.SiteConfiguration;
import com.mckay.engine.model.SiteProfile;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 站点注册表（设计 §19 AI 路由表）：已知站点（name → 档案）。
 * 数据源 = site-config 集合（共享 Strapi 下每站一条 {@code site} 记录）。
 * 站点档案 = CMS 站点组合的"路由表"：defaultLocale/supportedLocales/brandName/domain/seoTitle/baseUrl。
 */

public class SiteRegistryService {
    private final SiteConfigService siteConfig;

    public SiteRegistryService(SiteConfigService siteConfig) {
        this.siteConfig = siteConfig;
    }

    /** 列出全部已知站点档案（AI/运维路由表）。 */
    public List<SiteProfile> listSites() {
        return siteConfig.listSiteConfigs().stream()
            .map(this::profile)
            .collect(Collectors.toList());
    }

    /** 取单个站点档案；未知站点返回 null。 */
    public SiteProfile getSite(String site) {
        return listSites().stream()
            .filter(p -> p.site().equals(site))
            .findFirst()
            .orElse(null);
    }

    /** site-config 记录 → 路由表档案；baseUrl 缺省回退 domain（无 scheme 前补 https://）。 */
    private SiteProfile profile(SiteConfiguration c) {
        String domain = c.domain() == null ? "" : c.domain();
        String baseUrl = domain;
        if (!domain.isEmpty() && !domain.contains("://")) {
            baseUrl = "https://" + domain;
        }
        return new SiteProfile(
            c.site(),
            c.defaultLocale(),
            c.supportedLocales() == null ? List.of() : c.supportedLocales(),
            c.brandName(),
            domain,
            c.seoTitle(),
            baseUrl);
    }
}