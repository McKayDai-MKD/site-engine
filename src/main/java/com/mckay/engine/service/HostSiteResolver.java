package com.mckay.engine.service;

import io.micronaut.http.HttpRequest;

import java.util.Locale;
import java.util.Set;

/** 多租户：Host 子域名 → site。平台域名可配；保留子域名（portal/admin/manager/api）不当作客户站。 */
public class HostSiteResolver implements SiteResolver {
    private static final Set<String> RESERVED = Set.of("portal", "admin", "manager", "api", "www");
    private final String platformDomain;

    public HostSiteResolver(String platformDomain) {
        this.platformDomain = (platformDomain == null) ? "" : platformDomain.toLowerCase(Locale.ROOT);
    }

    @Override
    public String resolve(HttpRequest<?> request) {
        if (platformDomain.isEmpty()) return null;
        String host = request.getHeaders().get("Host");
        if (host == null || host.isEmpty()) {
            host = request.getHeaders().get("X-Forwarded-Host");
        }
        if (host == null || host.isEmpty()) return null;
        String h = host.toLowerCase(Locale.ROOT);
        int colon = h.indexOf(':');
        if (colon > 0) h = h.substring(0, colon);
        String suffix = "." + platformDomain;
        if (!h.endsWith(suffix)) return null;
        String brand = h.substring(0, h.length() - suffix.length());
        if (brand.isEmpty() || brand.contains(".") || RESERVED.contains(brand)) return null;
        return brand;
    }
}