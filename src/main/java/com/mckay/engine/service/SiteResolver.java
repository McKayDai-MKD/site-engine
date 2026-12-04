package com.mckay.engine.service;

import io.micronaut.http.HttpRequest;

/**
 * 多租户站点解析策略（P4，开闭原则：入口依赖此接口，新增解析策略=新实现）。
 * FixedSiteResolver  → 单站模式：恒返回配置的 cms.site（向后兼容）
 * HostSiteResolver   → 多租户：{brand}.{PLATFORM_DOMAIN} → brand 即 site
 * CompositeSiteResolver → Host 优先，无匹配回退 Fixed
 */
public interface SiteResolver {
    /** 从请求解析 site；无法解析返回 null（调用方按需回退）。 */
    String resolve(HttpRequest<?> request);

    /** 解析 site；resolver 为 null 或返回 null/空 → 回退 fallback。供 controller 统一按请求解析。 */
    static String resolveOr(SiteResolver resolver, HttpRequest<?> request, String fallback) {
        if (resolver != null) {
            String s = resolver.resolve(request);
            if (s != null && !s.isEmpty()) return s;
        }
        return fallback == null ? "" : fallback;
    }

    /** 单站模式工厂（Task 2 EngineBeans 使用）。 */
    static SiteResolver fixed(String site) {
        return new FixedSiteResolver(site);
    }

    /** 多租户 Host 解析工厂。 */
    static SiteResolver host(String platformDomain) {
        return new HostSiteResolver(platformDomain);
    }

    /** 组合工厂：primary 优先，失败回退 fallback。 */
    static SiteResolver composite(SiteResolver primary, SiteResolver fallback) {
        return new CompositeSiteResolver(primary, fallback);
    }
}