package com.mckay.engine.controller;

import com.mckay.engine.cache.CacheService;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Post;
import jakarta.inject.Inject;

import java.util.List;

/**
 * 缓存失效端点：Strapi 发布内容后调 POST /api/cache/invalidate，按前缀清缓存。
 * 请求体 JSON：{ "prefixes": ["html:", "strapi:"] }。返回 200。
 *
 * 前缀对应 CacheKeyGenerator：
 *   html:{locale}:{slug}...  → 页面 HTML 缓存
 *   neg:{htmlKey}            → 缺失页 negative 缓存（由 html: 前缀间接覆盖，无需单独声明）
 *   strapi:{path}            → Strapi 数据层缓存
 *   section-registry         → section-registry 映射缓存（F4：改 section-registries 后需清此前缀刷新分区映射）
 *
 * 注意：刷新分区注册表映射需同时清 `section-registry` 与 `strapi:`（后者含底层 REST 缓存）。
 */
@Controller("/api/cache")
public class CacheController {
    private final CacheService cacheService;

    @Inject
    public CacheController(CacheService cacheService) {
        this.cacheService = cacheService;
    }

    /** 失效请求体：prefixes 是要清除的缓存 key 前缀列表。 */
    public record InvalidateRequest(List<String> prefixes) {}

    /** POST /api/cache/invalidate → 按前缀删除缓存。返回 200。 */
    @Post("/invalidate")
    public HttpResponse<Void> invalidate(@Body InvalidateRequest body) {
        if (body != null && body.prefixes() != null) {
            for (String prefix : body.prefixes()) {
                if (prefix != null && !prefix.isBlank()) {
                    cacheService.deleteByPrefix(prefix);
                }
            }
        }
        return HttpResponse.<Void>ok();
    }

    /** 可测重载：带 HttpRequest（route 层测试）。逻辑同 invalidate(@Body)。 */
    public HttpResponse<Void> invalidate(InvalidateRequest body, HttpRequest<?> request) {
        return invalidate(body);
    }
}