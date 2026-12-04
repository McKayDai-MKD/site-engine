package com.mckay.engine.service;

import io.micronaut.http.HttpRequest;

/** 单站模式：恒返回配置的 site（cms.site），任何请求不分站。 */
public class FixedSiteResolver implements SiteResolver {
    private final String site;

    public FixedSiteResolver(String site) {
        this.site = site == null ? "" : site;
    }

    @Override
    public String resolve(HttpRequest<?> request) {
        return site;
    }
}