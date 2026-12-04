package com.mckay.engine.service;

import io.micronaut.http.HttpRequest;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SiteResolverTest {

    private HttpRequest<?> req(String host, String xff) {
        io.micronaut.http.MutableHttpRequest<?> r = HttpRequest.GET("/en/home");
        if (host != null) r.getHeaders().add("Host", host);
        if (xff != null) r.getHeaders().add("X-Forwarded-Host", xff);
        return r;
    }

    // ---- FixedSiteResolver：单站模式，恒返回 cms.site ----
    @Test void fixedAlwaysReturnsConfiguredSite() {
        SiteResolver r = new FixedSiteResolver("demo-site");
        assertEquals("demo-site", r.resolve(req("whatever.com", null)));
    }
    @Test void fixedReturnsEmptyForUnsetSite() {
        SiteResolver r = new FixedSiteResolver("");
        assertEquals("", r.resolve(req("hose.mk-service.cn", null)));
    }

    // ---- HostSiteResolver：多租户，Host 子域名 → site ----
    @Test void hostResolvesBrandSubdomain() {
        SiteResolver r = new HostSiteResolver("mk-service.cn");
        assertEquals("hose", r.resolve(req("hose.mk-service.cn", null)));
    }
    @Test void hostIgnoresPort() {
        SiteResolver r = new HostSiteResolver("mk-service.cn");
        assertEquals("hose", r.resolve(req("hose.mk-service.cn:8080", null)));
    }
    @Test void hostFallsBackToXForwardedHost() {
        SiteResolver r = new HostSiteResolver("mk-service.cn");
        assertEquals("hose", r.resolve(req(null, "hose.mk-service.cn")));
    }
    @Test void hostReturnsNullWhenPlatformDomainUnset() {
        SiteResolver r = new HostSiteResolver("");
        assertNull(r.resolve(req("hose.mk-service.cn", null)));
    }
    @Test void hostRejectsReservedCaseInsensitive() {
        SiteResolver r = new HostSiteResolver("mk-service.cn");
        assertEquals("hose", r.resolve(req("HOSE.MK-SERVICE.CN", null)));
        assertNull(r.resolve(req("PORTAL.MK-SERVICE.CN", null)));
    }
    @Test void hostRejectsBarePlatformDomain() {
        SiteResolver r = new HostSiteResolver("mk-service.cn");
        assertNull(r.resolve(req("mk-service.cn", null)));
    }
    @Test void hostReturnsNullWhenHostNotUnderPlatformDomain() {
        SiteResolver r = new HostSiteResolver("mk-service.cn");
        assertNull(r.resolve(req("example.com", null)));
    }
    @Test void hostRejectsReservedPortalSubdomain() {
        SiteResolver r = new HostSiteResolver("mk-service.cn");
        assertNull(r.resolve(req("portal.mk-service.cn", null)));
        assertNull(r.resolve(req("admin.mk-service.cn", null)));
    }
    @Test void hostRejectsWwwSubdomain() {
        // www 是平台保留子域，不得解析成客户 site "www"
        SiteResolver r = new HostSiteResolver("mk-service.cn");
        assertNull(r.resolve(req("www.mk-service.cn", null)));
    }
    @Test void hostRejectsMultiLabelBrand() {
        SiteResolver r = new HostSiteResolver("mk-service.cn");
        assertNull(r.resolve(req("a.b.mk-service.cn", null)));
    }

    // ---- CompositeSiteResolver：Host 优先，无则回退 Fixed ----
    @Test void compositePrefersHostThenFallsBack() {
        SiteResolver composite = new CompositeSiteResolver(
            new HostSiteResolver("mk-service.cn"), new FixedSiteResolver("demo-site"));
        assertEquals("hose", composite.resolve(req("hose.mk-service.cn", null)));
        assertEquals("demo-site", composite.resolve(req("example.com", null)));
    }
    @Test void compositeFallsBackWhenPrimaryReturnsEmpty() {
        SiteResolver composite = new CompositeSiteResolver(
            new FixedSiteResolver(""), new FixedSiteResolver("demo-site"));
        assertEquals("demo-site", composite.resolve(req("hose.mk-service.cn", null)));
    }

    // ---- SiteResolver.resolveOr：controller 统一入口，resolver 命中/未命中/缺省回退 ----
    @Test void resolveOrFallsBackWhenResolverNull() {
        assertEquals("fallback", SiteResolver.resolveOr(null, req("hose.mk-service.cn", null), "fallback"));
    }
    @Test void resolveOrReturnsResolverHit() {
        SiteResolver r = SiteResolver.host("mk-service.cn");
        assertEquals("hose", SiteResolver.resolveOr(r, req("hose.mk-service.cn", null), "x"));
    }
    @Test void resolveOrFallsBackWhenResolverMisses() {
        SiteResolver r = SiteResolver.host("mk-service.cn");
        assertEquals("x", SiteResolver.resolveOr(r, req("example.com", null), "x"));
    }
    @Test void resolveOrNormalizesNullFallbackToEmpty() {
        assertEquals("", SiteResolver.resolveOr(null, req("example.com", null), null));
    }
}