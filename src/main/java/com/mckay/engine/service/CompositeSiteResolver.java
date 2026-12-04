package com.mckay.engine.service;

import io.micronaut.http.HttpRequest;

/** 组合：primary 解析优先（Host），失败回退 fallback（Fixed）。 */
public class CompositeSiteResolver implements SiteResolver {
    private final SiteResolver primary;
    private final SiteResolver fallback;

    public CompositeSiteResolver(SiteResolver primary, SiteResolver fallback) {
        this.primary = primary;
        this.fallback = fallback;
    }

    @Override
    public String resolve(HttpRequest<?> request) {
        String s = primary.resolve(request);
        return (s == null || s.isEmpty()) ? fallback.resolve(request) : s;
    }
}