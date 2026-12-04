package com.mckay.engine.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.datasource.QueryEncoding;
import com.mckay.engine.datasource.StrapiClient;
import io.micronaut.context.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * legacy 站点 SEO head 数据读取（`site-configuration` 单例集合，非 Example 的 site-configs 集合）。
 *
 * <p>legacy www 的 SEOHeader 组件模板用 {@code {{ctx.site.SiteSEOConfig.Title}}} 等变量取 head
 * title/keywords/description。该数据不在 Example 的 site-config（集合，SiteConfiguration model）里，
 * 而在 legacy Strapi 的 {@code site-configuration} 单例的 {@code SiteSEOConfig} 组件字段中。本服务
 * 低层 StrapiClient 直读该单例，缓存 + 失败降级（与 LayoutService 同模式），返回首字母大写的
 * Map 供 PageRenderer 注入 {@code ctx.site.SiteSEOConfig}。</p>
 *
 * <p>集合名可配置（{@code cms.site-seo-config-collection}，默认 {@code site-configuration}），
 * 以适配不同站点的命名差异。读取失败/集合不存在 → 空 Map（additive no-op，Example 站不受影响）。</p>
 */
public class SiteConfigurationLegacyService { // EngineBeans @Bean 提供（勿加 @Singleton 防双候选）
    private static final Logger LOG = LoggerFactory.getLogger(SiteConfigurationLegacyService.class);
    static final String CACHE_PREFIX = "site-seo-config:";

    private final StrapiClient client;
    private final CacheService cache;
    private final ObjectMapper mapper;
    private final String collection;

    public SiteConfigurationLegacyService(StrapiClient client, CacheService cache, ObjectMapper mapper,
                                          @Value("${cms.site-seo-config-collection:site-configuration}") String collection) {
        this.client = client;
        this.cache = cache;
        this.mapper = mapper;
        this.collection = (collection == null || collection.isBlank()) ? "site-configuration" : collection;
    }

    /** 便捷构造（测试用）：默认集合 site-configuration。 */
    public SiteConfigurationLegacyService(StrapiClient client, CacheService cache, ObjectMapper mapper) {
        this(client, cache, mapper, "site-configuration");
    }

    /**
     * 取指定 locale 的 SiteSEOConfig 组件 → {@code Map}（键首字母大写：Title/MetaKeywords/
     * MetaDescription/CanonicalUrlLink）。带缓存。读取失败/集合不存在/无 SiteSEOConfig → 空 Map。
     */
    public Map<String, Object> getSiteSeoConfig(String locale) {
        String keyLocale = (locale == null || locale.isEmpty()) ? "en" : locale;
        return cache.tryGetValue(CACHE_PREFIX + keyLocale,
            () -> fetch(keyLocale), new TypeReference<Map<String, Object>>() {});
    }

    private Map<String, Object> fetch(String locale) {
        // site-configuration 是单例：GET /api/site-configuration?populate[SiteSEOConfig]=true&locale=en
        // 返回 { data: { ..., SiteSEOConfig: { Title, MetaKeywords, MetaDescription, CanonicalUrlLink } } }
        String query = "/api/" + collection
            + "?populate%5BSiteSEOConfig%5D=true&locale=" + QueryEncoding.encode(locale);
        try {
            JsonNode root = mapper.readTree(client.get(query));
            JsonNode data = root.path("data");
            if (data == null || data.isMissingNode() || data.isNull() || !data.isObject()) {
                return Map.of();
            }
            JsonNode seo = data.path("SiteSEOConfig");
            if (seo == null || seo.isMissingNode() || seo.isNull() || !seo.isObject()) {
                return Map.of();
            }
            Map<String, Object> m = new HashMap<>();
            putIfText(m, "Title", seo, "Title");
            putIfText(m, "MetaKeywords", seo, "MetaKeywords");
            putIfText(m, "MetaDescription", seo, "MetaDescription");
            putIfText(m, "CanonicalUrlLink", seo, "CanonicalUrlLink");
            return m;
        } catch (Exception e) {
            LOG.warn("site-configuration SiteSEOConfig read failed for locale {}: {}", locale, e.toString());
            return Map.of();
        }
    }

    /** 仅当源节点字段存在且为文本时写入目标 Map（规避 null——Map/liqp 对 null 处理不一致）。 */
    private static void putIfText(Map<String, Object> target, String key, JsonNode parent, String field) {
        JsonNode node = parent.path(field);
        if (node != null && !node.isMissingNode() && node.isTextual() && node.asText() != null
            && !node.asText().isEmpty()) {
            target.put(key, node.asText());
        }
    }
}