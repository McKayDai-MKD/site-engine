package com.mckay.engine.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CacheControllerTest {

    private CacheService newService() {
        return new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
    }

    @Test
    void invalidateClearsMatchingPrefixes() {
        CacheService svc = newService();
        svc.put("html:en:home", "a");
        svc.put("html:en:about", "b");
        svc.put("strapi:/api/pages", "c");
        CacheController ctrl = new CacheController(svc);

        HttpResponse<Void> resp = ctrl.invalidate(
            new CacheController.InvalidateRequest(List.of("html:")));

        assertEquals(200, resp.getStatus().getCode());
        assertNull(svc.get("html:en:home"), "html:en:home 应被删除");
        assertNull(svc.get("html:en:about"), "html:en:about 应被删除");
        assertEquals("c", svc.get("strapi:/api/pages"), "未声明前缀不应被删除");
    }

    @Test
    void invalidateMultiplePrefixesClearsAll() {
        CacheService svc = newService();
        svc.put("html:en:home", "a");
        svc.put("neg:html:en:home", "n");
        svc.put("strapi:/api/pages", "c");
        CacheController ctrl = new CacheController(svc);

        ctrl.invalidate(new CacheController.InvalidateRequest(List.of("html:", "strapi:")));

        assertNull(svc.get("html:en:home"));
        assertEquals("n", svc.get("neg:html:en:home"), "neg: 前缀不在列表内，不应被删除");
        assertNull(svc.get("strapi:/api/pages"));
    }

    @Test
    void invalidateEmptyPrefixesIsNoOp() {
        CacheService svc = newService();
        svc.put("html:en:home", "a");
        CacheController ctrl = new CacheController(svc);

        ctrl.invalidate(new CacheController.InvalidateRequest(List.of()));

        assertEquals("a", svc.get("html:en:home"));
    }

    @Test
    void invalidateRouteReturns200AndClearsCache() {
        CacheService svc = newService();
        svc.put("html:en:home", "a");
        CacheController ctrl = new CacheController(svc);

        HttpResponse<Void> resp = ctrl.invalidate(
            new CacheController.InvalidateRequest(List.of("html:")),
            HttpRequest.POST("/api/cache/invalidate", "{}"));

        assertEquals(200, resp.getStatus().getCode());
        assertNull(svc.get("html:en:home"));
    }
}