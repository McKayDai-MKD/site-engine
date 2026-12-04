package com.mckay.engine.util;

import com.mckay.engine.datasource.QueryEncoding;

import java.util.Map;
import java.util.stream.Collectors;

/** 页面 HTML 缓存 key：html:{locale}:{slug}[:site={site}][:k1=v1&k2=v2...]。 */
public final class CacheKeyGenerator {
    private CacheKeyGenerator() {}

    public static String pageHtml(String locale, String slug, String site, Map<String, String> queryParams) {
        return pageHtml(locale, slug, site, queryParams, null);
    }

    /** 详情页版：itemSlug 非空时缓存 key 含 :item={itemSlug}，避免不同详情条目互相污染缓存。 */
    public static String pageHtml(String locale, String slug, String site, Map<String, String> queryParams,
                                  String itemSlug) {
        return pageHtml(locale, slug, site, queryParams, itemSlug, null);
    }

    /** 整页布局版：layoutVersion 非空时 key 含 :lo={layoutVersion}，布局 templateCode 变化 → 不同 key，
     *  避免旧布局 HTML 残留缓存。layoutVersion 由 PageRenderer 从 layout.templateCode().hashCode() 派生。 */
    public static String pageHtml(String locale, String slug, String site, Map<String, String> queryParams,
                                  String itemSlug, String layoutVersion) {
        StringBuilder key = new StringBuilder("html:").append(locale).append(':').append(slug);
        if (site != null && !site.isEmpty()) key.append(":site=").append(site);
        if (itemSlug != null && !itemSlug.isEmpty()) key.append(":item=").append(QueryEncoding.encode(itemSlug));
        if (layoutVersion != null && !layoutVersion.isEmpty()) key.append(":lo=").append(QueryEncoding.encode(layoutVersion));
        if (queryParams != null && !queryParams.isEmpty()) {
            String encoded = queryParams.entrySet().stream()
                .filter(e -> e.getValue() != null && !e.getValue().isEmpty())
                .sorted(Map.Entry.comparingByKey())
                .map(e -> QueryEncoding.encode(e.getKey()) + "=" + QueryEncoding.encode(e.getValue()))
                .collect(Collectors.joining("&"));
            if (!encoded.isEmpty()) key.append(':').append(encoded);
        }
        return key.toString();
    }

    /**
     * 缺失页 negative cache key：derived from HTML key，独立前缀（neg:）避免污染正常 HTML 缓存。
     * 页面不存在(null)时写短 TTL marker，命中直接返回 null 防频繁 miss 打后端。
     */
    public static String negativePage(String htmlKey) {
        return "neg:" + htmlKey;
    }
}
